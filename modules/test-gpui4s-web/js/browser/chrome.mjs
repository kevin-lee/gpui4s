// Controls the installed Chrome through the Chrome DevTools Protocol, with no npm package. It needs
// Node.js 22 or later for the built-in WebSocket. The environment variable CHROME can give the path,
// and CHROME_ARGS can give more options, for example to draw on a machine with no graphics card.
import { spawn } from "node:child_process";
import { mkdtemp, readFile, rm } from "node:fs/promises";
import os from "node:os";
import path from "node:path";

const chromePath =
  process.env.CHROME ??
  (process.platform === "darwin"
    ? "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome"
    : "google-chrome");

const moreArgs = (process.env.CHROME_ARGS ?? "").split(" ").filter((arg) => arg !== "");

const timeoutMillis = 20_000;
const delay = (millis) => new Promise((resolve) => setTimeout(resolve, millis));

export async function waitFor(what, check, details = () => "") {
  const end = Date.now() + timeoutMillis;
  for (;;) {
    const result = await check();
    if (result) return result;
    if (Date.now() > end) throw new Error(`Timeout: ${what}\n${await details()}`);
    await delay(50);
  }
}

/** Starts an own Chrome. A hidden tab draws no frames, so the tests that run together share no window. */
export async function startChrome() {
  const profile = await mkdtemp(path.join(os.tmpdir(), "gpui4s-browser-test-"));
  const chrome = spawn(
    chromePath,
    [
      "--headless=new",
      "--no-first-run",
      "--no-default-browser-check",
      "--remote-debugging-port=0",
      `--user-data-dir=${profile}`,
      "--window-size=800,700",
      "--force-device-scale-factor=1",
      ...moreArgs,
      "about:blank",
    ],
    { stdio: "ignore" },
  );
  let launchError;
  chrome.once("error", (error) => (launchError = error));
  const exited = new Promise((resolve) => chrome.once("close", resolve));
  const close = async () => {
    chrome.kill();
    await exited;
    await rm(profile, { recursive: true, force: true, maxRetries: 5 });
  };
  try {
    const port = await waitFor("Chrome starts", async () => {
      if (launchError) throw launchError;
      const text = await readFile(path.join(profile, "DevToolsActivePort"), "utf8").catch(() => "");
      return text.split("\n")[0];
    });
    const target = await waitFor("Chrome has a page", async () => {
      const targets = await (await fetch(`http://127.0.0.1:${port}/json/list`)).json();
      return targets.find(({ type }) => type === "page");
    });
    const socket = new WebSocket(target.webSocketDebuggerUrl);
    await new Promise((resolve, reject) => {
      socket.addEventListener("open", resolve, { once: true });
      socket.addEventListener("error", reject, { once: true });
    });
    return { ...(await connect(socket)), close };
  } catch (error) {
    await close();
    throw error;
  }
}

async function connect(socket) {
  /** What the page did since `open`. */
  const seen = { console: [], exceptions: [], dialogs: [], choosers: [], loads: 0 };
  const pending = new Map();
  let lastId = 0;
  let script;
  const call = (method, params = {}) =>
    new Promise((resolve, reject) => {
      const id = ++lastId;
      pending.set(id, { resolve, reject });
      socket.send(JSON.stringify({ id, method, params }));
    });
  socket.addEventListener("message", ({ data }) => {
    const { id, method, params, result, error } = JSON.parse(data);
    if (id !== undefined) {
      const { resolve, reject } = pending.get(id);
      pending.delete(id);
      if (error) reject(new Error(error.message));
      else resolve(result);
    } else if (method === "Runtime.consoleAPICalled") {
      seen.console.push(params.args.map((arg) => arg.value ?? arg.description).join(" "));
    } else if (method === "Runtime.exceptionThrown") {
      const { exception, text } = params.exceptionDetails;
      seen.exceptions.push(exception?.description ?? text);
    } else if (method === "Page.javascriptDialogOpening") {
      seen.dialogs.push(params.type);
    } else if (method === "Page.fileChooserOpened") {
      seen.choosers.push(params);
    } else if (method === "Page.loadEventFired") {
      seen.loads++;
    }
  });
  const evaluate = async (expression) => {
    const { result, exceptionDetails } = await call("Runtime.evaluate", {
      expression,
      awaitPromise: true,
      returnByValue: true,
      // For `getEventListeners`.
      includeCommandLineAPI: true,
    });
    if (exceptionDetails) throw new Error(`${expression}: ${JSON.stringify(exceptionDetails)}`);
    return result.value;
  };
  // The command key is Meta on macOS, and Control on the other systems.
  const commandBit = process.platform === "darwin" ? 4 : 2;
  const compose = (text) =>
    call("Input.imeSetComposition", { text, selectionStart: text.length, selectionEnd: text.length });
  const commit = (text) => call("Input.insertText", { text });
  const pressWhileComposing = (key, place) =>
    call("Input.dispatchKeyEvent", { type: "rawKeyDown", key, code: place, modifiers: commandBit });
  await call("Runtime.enable");
  await call("Page.enable");

  return {
    seen,
    evaluate,
    /** Loads a page. `before` is JavaScript code that runs before the code of the page. */
    open: async (url, before = "") => {
      if (script) await call("Page.removeScriptToEvaluateOnNewDocument", { identifier: script });
      script = (await call("Page.addScriptToEvaluateOnNewDocument", { source: before })).identifier;
      // The old page ends first, so none of its lines can come after the reset.
      await call("Page.navigate", { url: "about:blank" });
      await waitFor("the old page is gone", async () => (await evaluate("location.href")) === "about:blank");
      Object.assign(seen, { console: [], exceptions: [], dialogs: [], choosers: [], loads: 0 });
      await call("Page.navigate", { url });
      await waitFor("the page loads", () => seen.loads === 1);
    },
    click: async ({ x, y }) => {
      const event = { x, y, button: "left", clickCount: 1 };
      await call("Input.dispatchMouseEvent", { type: "mouseMoved", x, y });
      await call("Input.dispatchMouseEvent", { type: "mousePressed", ...event });
      await call("Input.dispatchMouseEvent", { type: "mouseReleased", ...event });
    },
    /** `type` is `mouseMoved`, `mousePressed` or `mouseReleased`. */
    mouse: (type, { x, y }) =>
      call("Input.dispatchMouseEvent", { type, x, y, ...(type === "mouseMoved" ? {} : { button: "left", clickCount: 1 }) }),
    /** Moves the mouse while its left button is down. */
    drag: ({ x, y }) => call("Input.dispatchMouseEvent", { type: "mouseMoved", x, y, button: "left", buttons: 1 }),
    /** What Chrome does for files from another app. `type` is `dragEnter`, `dragOver` or `drop`. */
    dropFiles: (type, { x, y }, data) => call("Input.dispatchDragEvent", { type, x, y, data }),
    /** The file chooser never shows. With `cancels`, it is cancelled at once. Else the test selects files. */
    interceptFileChooser: ({ cancels }) => call("Page.setInterceptFileChooserDialog", { enabled: true, cancel: cancels }),
    /** Selects files in a file chooser from `seen.choosers`. */
    selectFiles: ({ backendNodeId }, files) => call("DOM.setFileInputFiles", { backendNodeId, files }),
    /** Puts the downloads into a folder. */
    allowDownloads: (folder) => call("Browser.setDownloadBehavior", { behavior: "allow", downloadPath: folder }),
    /** A positive `y` shows what is below, as in a browser. */
    wheel: ({ x, y }, deltaY) => call("Input.dispatchMouseEvent", { type: "mouseWheel", x, y, deltaX: 0, deltaY }),
    /** Presses and releases a key. `key` is the name of the browser, and `code` its number on Windows. Chrome moves its
     * own focus for the Tab key only when it knows the number.
     */
    key: async (key, { code = 0, text, shift = false, command = false, repeats = 0, edits = [] } = {}) => {
      const event = { key, windowsVirtualKeyCode: code, modifiers: (shift ? 8 : 0) + (command ? commandBit : 0) };
      // `edits` are the names of what the browser itself does for the key, for example `paste`. On macOS, the menu of
      // Chrome does it, and a test has no menu.
      const down = { type: text ? "keyDown" : "rawKeyDown", text, commands: edits, ...event };
      await call("Input.dispatchKeyEvent", down);
      for (let i = 0; i < repeats; i++) await call("Input.dispatchKeyEvent", { ...down, autoRepeat: true });
      await call("Input.dispatchKeyEvent", { type: "keyUp", ...event });
    },
    /** Types a text, one key after the other. It does not wait for the page, so the keys come as fast as possible. */
    type: (text) =>
      Promise.all(
        [...text].flatMap((character) => [
          call("Input.dispatchKeyEvent", { type: "keyDown", key: character, text: character }),
          call("Input.dispatchKeyEvent", { type: "keyUp", key: character }),
        ]),
      ),
    /** What the Input Method Editor (IME) does while its text is not finished. */
    compose,
    /** The IME finishes its text. */
    commit,
    /**
     * Presses a key with Command while the text of the IME is not finished, and does not release it. `place` is its place on the
     * keyboard, for example `KeyS`. Firefox gives it the name `Process`.
     */
    pressWhileComposing,
    /**
     * What a browser does for a key with Command that ends a Korean syllable, in the order that Chrome and Firefox have
     * with a real keyboard on macOS (issue #60). Chrome gives the same syllable again after the key.
     */
    endWithCommand: async (text, key, place) => {
      await pressWhileComposing(key, place);
      if (key !== "Process") await compose(text);
      await commit(text);
      await call("Input.dispatchKeyEvent", { type: "keyUp", key, code: place, modifiers: commandBit });
    },
    /** The page can use the clipboard, also with no question to the person. */
    allowClipboard: async () => {
      await call("Emulation.setFocusEmulationEnabled", { enabled: true });
      await call("Browser.grantPermissions", { permissions: ["clipboardReadWrite", "clipboardSanitizedWrite"] });
    },
    /** The browser refuses each use of the clipboard, as after a click on "Block". */
    denyClipboard: async () => {
      await call("Emulation.setFocusEmulationEnabled", { enabled: true });
      for (const name of ["clipboard-read", "clipboard-write"])
        await call("Browser.setPermission", { permission: { name }, setting: "denied" });
    },
    /** Waits until the browser drew 2 more frames. */
    nextFrames: () =>
      evaluate(`new Promise((done) => requestAnimationFrame(() => requestAnimationFrame(() => done(true))))`),
    screenshot: async () => (await call("Page.captureScreenshot", { format: "png" })).data,
    // These 2 do not wait, because Chrome can answer only after the dialog.
    reload: () => void call("Page.reload").catch(() => {}),
    closeTab: () => void call("Page.close").catch(() => {}),
    answerDialog: (leaves) => call("Page.handleJavaScriptDialog", { accept: leaves }),
  };
}
