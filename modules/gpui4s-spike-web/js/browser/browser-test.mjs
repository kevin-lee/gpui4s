// The browser test of the web spike. It controls the installed Chrome through the Chrome DevTools
// Protocol and needs no npm package. It needs Node.js 22 or later for the built-in WebSocket.
//
// Run it:  node browser-test.mjs <folder of the page> <JavaScript | WebAssembly> [screenshot file]
// The environment variable CHROME can give the path of Chrome.
import assert from "node:assert/strict";
import { spawn } from "node:child_process";
import { mkdtemp, readFile, rm, writeFile } from "node:fs/promises";
import os from "node:os";
import path from "node:path";
import { startServer } from "./server.mjs";

const [folder, output, screenshotFile] = process.argv.slice(2);
assert.ok(folder && ["JavaScript", "WebAssembly"].includes(output), "see the usage in this file");

const chromePath =
  process.env.CHROME ??
  (process.platform === "darwin"
    ? "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome"
    : "google-chrome");

const timeoutMillis = 30_000;
const delay = (millis) => new Promise((resolve) => setTimeout(resolve, millis));

async function waitFor(what, check, details = () => "") {
  const end = Date.now() + timeoutMillis;
  for (;;) {
    const result = await check();
    if (result) return result;
    if (Date.now() > end) throw new Error(`Timeout: ${what}\n${details()}`);
    await delay(50);
  }
}

/** Opens `url` in its own Chrome. A hidden tab draws no frames, so the test pages share no window. */
async function openPage(url) {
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

    const consoleLines = [];
    const exceptions = [];
    const pending = new Map();
    let lastId = 0;
    socket.addEventListener("message", ({ data }) => {
      const { id, method, params, result, error } = JSON.parse(data);
      if (id !== undefined) {
        const { resolve, reject } = pending.get(id);
        pending.delete(id);
        if (error) reject(new Error(error.message));
        else resolve(result);
      } else if (method === "Runtime.consoleAPICalled") {
        consoleLines.push(params.args.map((arg) => arg.value ?? arg.description).join(" "));
      } else if (method === "Runtime.exceptionThrown") {
        const { exception, text } = params.exceptionDetails;
        exceptions.push(exception?.description ?? text);
      }
    });
    const call = (method, params = {}) =>
      new Promise((resolve, reject) => {
        const id = ++lastId;
        pending.set(id, { resolve, reject });
        socket.send(JSON.stringify({ id, method, params }));
      });
    const evaluate = async (expression) => {
      const { result, exceptionDetails } = await call("Runtime.evaluate", {
        expression,
        awaitPromise: true,
        returnByValue: true,
      });
      assert.equal(exceptionDetails, undefined, JSON.stringify(exceptionDetails));
      return result.value;
    };
    const scalaLog = () => evaluate(`document.getElementById("scala-log")?.textContent ?? ""`);
    const details = () => [...consoleLines, ...exceptions].join("\n");

    await call("Runtime.enable");
    await call("Page.enable");
    await call("Page.navigate", { url });

    return {
      close,
      exceptions,
      evaluate,
      scalaLog,
      waitForConsole: (text) =>
        waitFor(`the console has "${text}"`, () => consoleLines.some((line) => line.includes(text)), details),
      waitForScala: (text) =>
        waitFor(`the page has "${text}"`, async () => (await scalaLog()).includes(text), details),
      /** Waits until the browser drew 2 more frames. */
      nextFrames: () =>
        evaluate(`new Promise((done) => requestAnimationFrame(() => requestAnimationFrame(() => done(true))))`),
      click: async (x, y) => {
        const event = { x, y, button: "left", clickCount: 1 };
        await call("Input.dispatchMouseEvent", { type: "mouseMoved", x, y });
        await call("Input.dispatchMouseEvent", { type: "mousePressed", ...event });
        await call("Input.dispatchMouseEvent", { type: "mouseReleased", ...event });
      },
      screenshot: async () => (await call("Page.captureScreenshot", { format: "png" })).data,
    };
  } catch (error) {
    await close();
    throw error;
  }
}

// The place and the colors of the fixed element (`rust/gpui4s-shim-core/src/lib.rs`).
const element = { left: 40, top: 40, width: 240, height: 120 };
const blue = [0x25, 0x63, 0xeb];
const background = [0x1e, 0x1e, 0x2e];
const inside = [element.left + element.width / 2, element.top + element.height / 2];
const outside = [400, 250];

/** Reads the screenshot in the page, and returns the colors of the points and the count of white pixels. */
const readPixels = (page, png, points) =>
  page.evaluate(`(async () => {
    const blob = await (await fetch("data:image/png;base64,${png}")).blob();
    const image = await createImageBitmap(blob);
    const context = new OffscreenCanvas(image.width, image.height).getContext("2d");
    context.drawImage(image, 0, 0);
    const colors = ${JSON.stringify(points)}.map(([x, y]) => [...context.getImageData(x, y, 1, 1).data.slice(0, 3)]);
    const area = context.getImageData(${element.left}, ${element.top}, ${element.width}, ${element.height}).data;
    let white = 0;
    for (let i = 0; i < area.length; i += 4) if (Math.min(area[i], area[i + 1], area[i + 2]) > 200) white++;
    return { colors, white };
  })()`);

const isColor = (actual, expected) => actual.every((value, index) => Math.abs(value - expected[index]) <= 4);

async function testClicks(origin) {
  const page = await openPage(`${origin}/`);
  try {
    await page.waitForScala("[scala] start: OK");
    await page.waitForConsole("[shim] window opened");
    await page.nextFrames();
    assert.match(await page.scalaLog(), new RegExp(`main: begin, output=${output}\n`));
    assert.equal(await page.evaluate("crossOriginIsolated"), false, "the page must need no COOP and COEP headers");

    const { left, top, width, height } = element;
    const [right, bottom] = [left + width, top + height];
    const corners = [[left + 2, top + 2], [right - 3, top + 2], [left + 2, bottom - 3], [right - 3, bottom - 3]];
    const around = [[left - 3, top + 9], [right + 2, top + 9], [left + 9, top - 3], [left + 9, bottom + 2]];
    // The first frame can come later than the window, so read the screenshot again until it is there.
    const png = await waitFor("the page shows the fixed element", async () => {
      const data = await page.screenshot();
      const { colors } = await readPixels(page, data, [corners[0]]);
      return isColor(colors[0], blue) && data;
    });
    if (screenshotFile) await writeFile(screenshotFile, Buffer.from(png, "base64"));
    const { colors, white } = await readPixels(page, png, [...corners, ...around]);
    colors.slice(0, 4).forEach((color) => assert.ok(isColor(color, blue), `not blue: ${color}`));
    colors.slice(4).forEach((color) => assert.ok(isColor(color, background), `not the background: ${color}`));
    assert.ok(white > 50, `the text "Click me" must be visible, but only ${white} pixels are white`);

    const event = (number) => `on_event #${number}: batch length=0, output=${output}`;
    await page.click(...inside);
    await page.waitForScala(event(1));
    await page.click(...outside);
    await page.nextFrames();
    await page.click(...inside);
    await page.waitForScala(event(2));
    await page.nextFrames();
    // 3 clicks and 2 events: the click outside the element called no Scala function.
    assert.equal((await page.scalaLog()).match(/on_event #/g).length, 2);
    assert.deepEqual(page.exceptions, []);
  } finally {
    await page.close();
  }
}

async function testErrors(origin) {
  const page = await openPage(`${origin}/?checks`);
  try {
    await page.waitForScala("check start after the panic:");
    const log = await page.scalaLog();
    for (const line of [
      "check start without callbacks: CallbacksNotSet:",
      "start: OK",
      "check second start: AlreadyStarted:",
      "check panic: Panicked:",
      "check start after the panic: Panicked:",
    ]) {
      assert.ok(log.includes(`[scala] ${line}`), `the page must have "${line}":\n${log}`);
    }
    await page.waitForConsole("testPanic: this panic is the test of the error rule");
  } finally {
    await page.close();
  }
}

const server = await startServer(folder);
try {
  const tests = [
    ["the page shows the fixed element, and a click on it calls Scala", testClicks],
    ["the facade gives a typed error for each wrong call and for a Rust panic", testErrors],
  ];
  const results = await Promise.allSettled(tests.map(([, run]) => run(server.origin)));
  results.forEach(({ status, reason }, index) => {
    console.log(`${status === "fulfilled" ? "ok" : "FAILED"} [${output}] ${tests[index][0]}`);
    if (reason) console.log(reason.stack);
  });
  process.exitCode = results.every(({ status }) => status === "fulfilled") ? 0 : 1;
} finally {
  server.close();
}
