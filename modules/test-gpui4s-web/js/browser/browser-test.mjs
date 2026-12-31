// The browser test of the `js/` backend and of the examples. `sbt testBrowser` builds the pages and runs it for both
// outputs of Scala.js.
//
// Run it:  node browser-test.mjs <JavaScript | WebAssembly> <folder for screenshots> <project>=<folder of its page> ...
import assert from "node:assert/strict";
import { mkdir, mkdtemp, readdir, readFile, rm, truncate, writeFile } from "node:fs/promises";
import os from "node:os";
import path from "node:path";
import { startServer } from "../../../../examples/web/server.mjs";
import { startChrome, waitFor } from "./chrome.mjs";

const [output, imageFolder, ...pageArguments] = process.argv.slice(2);
assert.ok(["JavaScript", "WebAssembly"].includes(output) && imageFolder, "see the usage in this file");
const folders = Object.fromEntries(pageArguments.map((argument) => argument.split("=")));

const green = [0x2e, 0x7d, 0x32];
const white = [0xff, 0xff, 0xff];
const red = [0xd5, 0x00, 0x00];

/** Finds the rectangles with this color in a screenshot, in the order in which a person reads. */
const findBoxes = (page, png, color, tolerance = 4) =>
  page.evaluate(`(async () => {
    const image = await createImageBitmap(await (await fetch("data:image/png;base64,${png}")).blob());
    const { width, height } = image;
    const context = new OffscreenCanvas(width, height).getContext("2d");
    context.drawImage(image, 0, 0);
    const data = context.getImageData(0, 0, width, height).data;
    const is = (at) => ${JSON.stringify(color)}.every((value, i) => Math.abs(data[at * 4 + i] - value) <= ${tolerance});
    const seen = new Uint8Array(width * height);
    const boxes = [];
    for (let first = 0; first < seen.length; first++) {
      if (seen[first] || !is(first)) continue;
      const box = { left: width, top: height, right: 0, bottom: 0, pixels: 0 };
      const waiting = [first];
      seen[first] = 1;
      while (waiting.length > 0) {
        const at = waiting.pop();
        const x = at % width, y = (at - x) / width;
        box.left = Math.min(box.left, x); box.right = Math.max(box.right, x);
        box.top = Math.min(box.top, y); box.bottom = Math.max(box.bottom, y);
        box.pixels++;
        for (const [next, ok] of [[at - 1, x > 0], [at + 1, x < width - 1], [at - width, y > 0], [at + width, y < height - 1]])
          if (ok && !seen[next] && is(next)) { seen[next] = 1; waiting.push(next); }
      }
      boxes.push(box);
    }
    return boxes.sort((a, b) => a.top - b.top || a.left - b.left);
  })()`);

/** One page with an app, as a person sees and uses it. */
async function openApp(chrome, url, { labels = [], before = "" } = {}) {
  await chrome.open(url, before);
  const details = async () =>
    [...chrome.seen.console, ...chrome.seen.exceptions, `texts: ${await texts()}`].join("\n");
  const texts = () =>
    chrome.evaluate(`import("gpui4s-shim-web").then((shim) => shim.testDrawnTexts()).catch(() => [])`);
  const app = {
    texts,
    waitForTexts: (...expected) =>
      waitFor(
        `the window shows ${JSON.stringify(expected)}`,
        async () => {
          const shown = await texts();
          return expected.every((text) => shown.includes(text));
        },
        details,
      ),
    canvasCount: () => chrome.evaluate(`document.querySelectorAll("canvas").length`),
    waitForEnd: () => waitFor("the canvas goes away", async () => (await app.canvasCount()) === 0, details),
    /** If the page asks before it goes away. */
    asks: () => chrome.evaluate(`(getEventListeners(window).beforeunload ?? []).length`),
    errors: () => chrome.evaluate(`globalThis.gpui4sTest?.errors ?? []`),
    saveScreenshot: async (name) =>
      writeFile(path.join(imageFolder, `${name}.png`), Buffer.from(await chrome.screenshot(), "base64")),
  };
  if (labels.length === 0) return app;

  // The buttons show in the pixels, so this also proves that the browser drew the window.
  const buttons = await waitFor(
    `the page shows ${labels.length} buttons`,
    async () => {
      const boxes = await findBoxes(chrome, await chrome.screenshot(), green);
      // The holes of a letter are own small boxes.
      const large = boxes.filter(({ left, right, top, bottom }) => right - left > 20 && bottom - top > 20);
      return large.length === labels.length && large;
    },
    details,
  );
  const shown = await texts();
  assert.deepEqual(shown.filter((text) => labels.includes(text)), labels, "the buttons have this order");
  return {
    ...app,
    click: (label) => {
      const { left, top } = buttons[labels.indexOf(label)];
      return chrome.click({ x: left + 4, y: top + 4 });
    },
  };
}

/** Finds the prompt that GPUI draws in the window. Its last 2 lines are the buttons. */
async function findPrompt(chrome) {
  const box = await waitFor("the page shows the question", async () => {
    const boxes = await findBoxes(chrome, await chrome.screenshot(), white);
    return boxes.find(({ left, right, top, bottom }) => right - left > 200 && bottom - top > 80);
  });
  const x = (box.left + box.right) / 2;
  return { height: box.bottom - box.top + 1, wait: { x, y: box.bottom - 53 }, quitNow: { x, y: box.bottom - 24 } };
}

const isPromptOpen = async (chrome) =>
  (await findBoxes(chrome, await chrome.screenshot(), white)).some(
    ({ left, right, top, bottom }) => right - left > 200 && bottom - top > 80,
  );

/** Reloads the page or closes the tab, and stays on the page when the browser asks. */
async function leaveAndStay(chrome, leave) {
  const before = chrome.seen.dialogs.length;
  leave();
  await waitFor("the browser asks", () => chrome.seen.dialogs.length > before);
  await chrome.answerDialog(false);
  // Chrome ignores a new close while it still ends the question. An answer of the page comes after that.
  await chrome.evaluate("true");
  assert.equal(chrome.seen.dialogs.at(-1), "beforeunload");
  assert.equal(chrome.seen.loads, 1, "the page must stay");
}

/** The page loads again. `asks` tells if the browser must ask first. */
async function reload(chrome, { asks }) {
  const dialogs = chrome.seen.dialogs.length;
  chrome.reload();
  if (asks) {
    await waitFor("the browser asks", () => chrome.seen.dialogs.length > dialogs);
    await chrome.answerDialog(true);
  }
  await waitFor("the page loads again", () => chrome.seen.loads === 2);
  assert.equal(chrome.seen.dialogs.length, dialogs + (asks ? 1 : 0));
}

function assertNoProblem(chrome) {
  assert.deepEqual(chrome.seen.exceptions, []);
  assert.deepEqual(chrome.seen.console.filter((line) => /\[gpui4s\]|panicked|WebPlatform::quit/.test(line)), []);
}

const testButtons = ["One", "Many", "Save", "Quit", "Quit now", "Panic"];

/** Ends the work of `count` clicks on "Save". */
async function finishSaves(chrome, count, succeeds) {
  await waitFor(`${count} saves run`, async () => (await chrome.evaluate("gpui4sTest.countSaves()")) === count);
  await chrome.evaluate(`gpui4sTest.finishSaves(${succeeds})`);
}

async function testCounter(chrome, { counterJS }) {
  // The app marks no work, so it must never add the listener. The page keeps each name that it adds.
  const before = `
    globalThis.added = [];
    const add = EventTarget.prototype.addEventListener;
    EventTarget.prototype.addEventListener = function (name, ...rest) {
      added.push(name);
      return add.call(this, name, ...rest);
    };`;
  const app = await openApp(chrome, counterJS, { labels: ["-", "+"], before });
  await app.waitForTexts("Count: 0");
  assert.equal(await chrome.evaluate("document.title"), "Counter");
  assert.equal(await chrome.evaluate("crossOriginIsolated"), false, "the page must need no COOP and COEP headers");
  await app.click("+");
  await app.waitForTexts("Count: 1");
  await app.saveScreenshot("counter");
  for (let i = 0; i < 3; i++) await app.click("-");
  await app.waitForTexts("Count: -2");
  const added = await chrome.evaluate("added");
  assert.ok(added.includes("pointerdown"), "the test must see the listeners that GPUI adds");
  assert.ok(!added.includes("beforeunload"));
  await reload(chrome, { asks: false });
  assertNoProblem(chrome);
}

async function testWebGl(chrome, { counterJS }) {
  const before = `Object.defineProperty(Navigator.prototype, "gpu", { value: undefined });`;
  const app = await openApp(chrome, counterJS, { labels: ["-", "+"], before });
  assert.ok(chrome.seen.console.some((line) => line.includes("Browser graphics initialized successfully with Gl")));
  await app.click("+");
  await app.waitForTexts("Count: 1");
  assertNoProblem(chrome);
}

async function testEffects(chrome, { effectsJS }) {
  const labels = ["Load", "Load and fail", "Click", "Save", "Save and fail", "Quit"];
  const app = await openApp(chrome, effectsJS, { labels });
  await app.click("Load");
  await app.waitForTexts("Loading");
  await app.click("Click");
  await app.waitForTexts("Loading", "Clicks: 1");
  await app.waitForTexts("Loaded: a text from a timer", "Clicks: 1");
  await app.click("Load and fail");
  await app.waitForTexts("Failed: no connection");
  await app.click("Save");
  await app.waitForTexts("Saving");
  await leaveAndStay(chrome, chrome.reload);
  await app.click("Quit");
  const { quitNow, height } = await findPrompt(chrome);
  await app.saveScreenshot("effects-question");
  // With 1 line for the message and 1 for the detail, it has 135 pixels. The default detail needs several lines.
  assert.ok(height > 160, `the question must show its whole text, but it has a height of ${height}`);
  await chrome.click(quitNow);
  await app.waitForEnd();
  assert.equal(await app.asks(), 0);
  assertNoProblem(chrome);
}

async function testResults(chrome, { webTestJS }) {
  const app = await openApp(chrome, webTestJS, { labels: testButtons });
  // The first command starts after `WindowOpened`, and `main` returned long before that.
  await app.waitForTexts("Opened", "Results: 0");
  await app.click("One");
  await app.waitForTexts("Results: 1");
  await app.click("Many");
  await app.waitForTexts("Results: 201");
  await app.saveScreenshot("test-app");
  const korean = await findBoxes(chrome, await chrome.screenshot(), red);
  // The strokes have different shapes. A font without the 2 syllables gives 2 equal empty boxes.
  const shapes = new Set(korean.map(({ left, right, top, bottom, pixels }) => [right - left, bottom - top, pixels].join()));
  assert.ok(shapes.size >= 4, `the Korean text must show, but its parts are ${JSON.stringify(korean)}`);
  assert.deepEqual(await app.errors(), []);
  assertNoProblem(chrome);
}

async function testBeforeUnload(chrome, { webTestJS }) {
  const app = await openApp(chrome, webTestJS, { labels: testButtons });
  await app.waitForTexts("Opened");
  assert.equal(await app.asks(), 0);
  await app.click("Save");
  await waitFor("the page gets the listener", async () => (await app.asks()) === 1);
  await app.click("Save");
  await app.click("One");
  await app.waitForTexts("Results: 1");
  assert.equal(await app.asks(), 1);

  await leaveAndStay(chrome, chrome.reload);
  await leaveAndStay(chrome, chrome.closeTab);
  await app.click("One");
  await app.waitForTexts("Results: 2");
  await finishSaves(chrome, 2, true);
  await app.waitForTexts("Saves: saved, saved");
  assert.equal(await app.asks(), 0);

  // A failure ends the work too.
  await app.click("Save");
  await waitFor("the page gets the listener again", async () => (await app.asks()) === 1);
  await finishSaves(chrome, 1, false);
  await app.waitForTexts("Saves: the disk is full, saved, saved");
  assert.equal(await app.asks(), 0);
  assert.deepEqual(await app.errors(), []);
  await reload(chrome, { asks: false });
  assertNoProblem(chrome);

  await openApp(chrome, webTestJS, { labels: testButtons }).then((again) => again.click("Save"));
  await waitFor("the page gets the listener", async () => (await app.asks()) === 1);
  await reload(chrome, { asks: true });
}

async function testQuit(chrome, { webTestJS }) {
  const open = async () => {
    const app = await openApp(chrome, webTestJS, { labels: testButtons });
    await app.waitForTexts("Opened");
    return app;
  };
  const end = async (app, savesLeft) => {
    await app.waitForEnd();
    assert.equal(await app.asks(), 0);
    // The page keeps no listener for the keys and the IME.
    assert.equal(await chrome.evaluate(`Object.keys(getEventListeners(window)).filter((name) => /^(key|composition)/.test(name)).length`), 0);
    // Late results change nothing.
    await finishSaves(chrome, savesLeft, true);
    await chrome.nextFrames();
    assert.deepEqual(await app.errors(), []);
    assertNoProblem(chrome);
  };

  // `Cmd.quit` with no work ends the app at once.
  let app = await open();
  await app.click("Quit");
  await end(app, 0);

  // With work: "wait". The app draws behind the question, and a click does not reach it.
  app = await open();
  await app.click("Save");
  await app.click("One");
  await app.click("Quit");
  const { wait } = await findPrompt(chrome);
  await app.saveScreenshot("question");
  await app.waitForTexts("Results: 1");
  await app.click("One");
  await app.click("Quit now");
  await chrome.nextFrames();
  await chrome.click(wait);
  await waitFor("the question goes away", async () => !(await isPromptOpen(chrome)));
  await app.click("Many");
  await app.waitForTexts("Results: 201");
  assert.equal(await app.asks(), 1);
  // The app ends by itself after the work.
  await finishSaves(chrome, 1, true);
  await end(app, 0);

  // With work: "quit now".
  app = await open();
  await app.click("Save");
  await app.click("Quit");
  await chrome.click((await findPrompt(chrome)).quitNow);
  await end(app, 1);

  // `Cmd.quitNow` asks nothing.
  app = await open();
  await app.click("Save");
  await waitFor("the page gets the listener", async () => (await app.asks()) === 1);
  await app.click("Quit now");
  await end(app, 1);
}

const page = [0xf5, 0xf5, 0xf5];
const pageHover = [0xff, 0xf3, 0xc4];
const area = [0xe3, 0xf2, 0xfd];
const greenHover = [0x1b, 0x5e, 0x20];
/** The color of a button that is pressed: its hover color with an opacity of 0.6 over the page. */
const greenPressed = greenHover.map((value, i) => Math.round(value * 0.6 + page[i] * 0.4));

const middleOf = ({ left, right, top, bottom }) => ({ x: (left + right) / 2, y: (top + bottom) / 2 });
const cursorOf = (chrome) => chrome.evaluate(`getComputedStyle(document.querySelector("canvas")).cursor`);

/** The to-do list: the styles of the states, the scroll offset, the cursor and each mouse event. */
async function testTodo(chrome, { todoJS }) {
  const app = await openApp(chrome, todoJS);
  const large = async (color, width, height) =>
    (await findBoxes(chrome, await chrome.screenshot(), color)).filter(
      ({ left, right, top, bottom }) => right - left > width && bottom - top > height,
    );
  const waitForBox = (what, color, width, height, index = 0) =>
    waitFor(what, async () => (await large(color, width, height))[index], async () => JSON.stringify(await app.texts()));
  await app.waitForTexts("12 of 12 open", "Below the mouse: nothing", "Scroll events: 0", "New task");
  // The title for "Add" below.
  await chrome.key("Tab", tab);
  await chrome.type("Buy milk");
  await app.waitForTexts("Buy milk");

  // The first row gets its hover style, and `onHover` tells the app about it.
  const firstRow = await waitForBox("the page shows the text field and the rows", white, 300, 20, 1);
  await chrome.mouse("mouseMoved", { x: firstRow.left + 30, y: middleOf(firstRow).y });
  await app.waitForTexts("Below the mouse: Task 1");
  const hovered = await waitForBox("the row gets the hover color", pageHover, 300, 20);
  assert.equal(hovered.top, firstRow.top);

  // A scroll moves the rows, and `onScroll` gets each event. The next row is below the mouse then.
  const step = await waitFor("the next row shows", async () => {
    const next = (await large(white, 300, 20)).find(({ top }) => top > firstRow.top);
    return next && next.top - firstRow.top;
  });
  await chrome.wheel(middleOf(firstRow), step);
  await app.waitForTexts("Scroll events: 1", "Below the mouse: Task 2");
  await app.saveScreenshot("todo-scrolled");

  // The offset stays when the list gets a new first row: the row above the mouse is Task 1 then.
  const add = await waitForBox("the page shows Add", green, 20, 10);
  const inAdd = { x: add.left + 4, y: middleOf(add).y };
  await chrome.mouse("mouseMoved", inAdd);
  await app.waitForTexts("Below the mouse: nothing");
  await waitForBox("Add gets the hover color", greenHover, 20, 10);
  assert.equal(await cursorOf(chrome), "pointer");
  await chrome.mouse("mousePressed", inAdd);
  await waitForBox("Add gets the color of a press", greenPressed, 20, 10);
  await chrome.mouse("mouseReleased", inAdd);
  await app.waitForTexts("13 of 13 open", "Buy milk", "New task");
  await waitForBox("Add gets the hover color back", greenHover, 20, 10);
  await chrome.mouse("mouseMoved", { x: firstRow.left + 30, y: middleOf(firstRow).y });
  await app.waitForTexts("Below the mouse: Task 1", "Scroll events: 1");

  // The area at the bottom gets the moves.
  const pointer = await waitForBox("the page shows the area", area, 300, 30);
  const place = { x: pointer.left + 200, y: pointer.top + 50 };
  await chrome.mouse("mouseMoved", { x: place.x - 10, y: place.y });
  await chrome.mouse("mouseMoved", place);
  await app.waitForTexts(`The mouse is at ${place.x}, ${place.y}`);
  assert.equal(await cursorOf(chrome), "crosshair");
  await chrome.mouse("mouseMoved", { x: place.x, y: 5 });
  await app.waitForTexts("Move the mouse here");
  assertNoProblem(chrome);
}

const eventLog = (chrome) => chrome.evaluate("gpui4sTest.events");

/** The page `?mouse` writes each message and counts the calls of `view`. */
async function testMouse(chrome, { webTestJS }) {
  const app = await openApp(chrome, `${webTestJS}?mouse`);
  await app.waitForTexts("Mouse test");
  const box = await waitFor("the page shows the box", async () =>
    (await findBoxes(chrome, await chrome.screenshot(), green)).find(({ left, right }) => right - left > 100),
  );
  const at = (dx, dy) => ({ x: box.left + dx, y: box.top + dy });
  const waitForLog = (what, check) =>
    waitFor(what, async () => check(await eventLog(chrome)), async () => JSON.stringify(await eventLog(chrome)));

  await chrome.mouse("mouseMoved", at(10, 10));
  await waitForLog("the box gets the first events", (log) => log.includes("hover Entered") && log.includes("move 10,10"));
  await chrome.mouse("mousePressed", at(10, 10));
  await chrome.mouse("mouseReleased", at(10, 10));
  await chrome.wheel(at(10, 10), 30);
  await waitForLog("the box gets the buttons and the scroll", (log) => log.at(-1) === "scroll -30");
  const log = await eventLog(chrome);
  assert.deepEqual(log.filter((line) => /^(down|up|scroll)/.test(line)), ["down Left 1", "up Left 1", "scroll -30"]);

  // The page sends 20 moves in one task, so they are in one frame. `update` gets each one, and `view` runs one time.
  const before = await chrome.evaluate(`(async () => {
    await new Promise((done) => requestAnimationFrame(() => requestAnimationFrame(done)));
    gpui4sTest.events.length = 0;
    const views = gpui4sTest.countViews();
    const canvas = document.querySelector("canvas");
    for (let i = 1; i <= 20; i++)
      canvas.dispatchEvent(new PointerEvent("pointermove", {
        clientX: ${box.left} + i, clientY: ${box.top} + 5, pointerId: 1, pointerType: "mouse", bubbles: true, cancelable: true,
      }));
    return views;
  })()`);
  await waitForLog("each move arrives", (log) => log.length === 20);
  assert.deepEqual(await eventLog(chrome), Array.from({ length: 20 }, (_, i) => `move ${i + 1},5`));
  assert.equal((await chrome.evaluate("gpui4sTest.countViews()")) - before, 1);

  await chrome.mouse("mouseMoved", { x: box.right + 50, y: box.bottom + 50 });
  await waitForLog("the mouse leaves", (log) => log.at(-1) === "hover Left");

  // A question of GPUI is over the app, so the box gets nothing.
  await chrome.evaluate("gpui4sTest.ask()");
  const { wait } = await findPrompt(chrome);
  await chrome.evaluate("void (gpui4sTest.events.length = 0)");
  await chrome.mouse("mouseMoved", at(3, 3));
  await chrome.mouse("mousePressed", at(3, 3));
  await chrome.mouse("mouseReleased", at(3, 3));
  await chrome.wheel(at(3, 3), 30);
  await chrome.nextFrames();
  assert.deepEqual(await eventLog(chrome), []);
  await chrome.click(wait);
  await waitFor("the question goes away", async () => !(await isPromptOpen(chrome)));
  await chrome.mouse("mouseMoved", at(4, 4));
  await waitForLog("the box gets the mouse again", (log) => log.includes("move 4,4"));
  assert.deepEqual(await app.errors(), []);
  assertNoProblem(chrome);
}

const tab = { code: 9 };

/** The page `?keys` writes each message. */
async function testKeys(chrome, { webTestJS }) {
  const app = await openApp(chrome, `${webTestJS}?keys`);
  await app.waitForTexts("Key test");
  const takeLog = async (what, count) => {
    await waitFor(
      what,
      async () => (await eventLog(chrome)).length >= count,
      async () => JSON.stringify(await eventLog(chrome)),
    );
    await chrome.nextFrames();
    return chrome.evaluate("gpui4sTest.events.splice(0)");
  };
  // The page has an own element that can have the focus. Tab must not go there while the app has a tab stop.
  await chrome.evaluate(`void document.body.append(Object.assign(document.createElement("button"), { id: "own" }))`);

  // The app has the keyboard from the start, with no click.
  await chrome.key("Tab", tab);
  assert.deepEqual(await takeLog("the first box gets the focus", 2), ["focus first", "up tab/-/"]);
  const isGreen = async () => (await findBoxes(chrome, await chrome.screenshot(), green)).find(({ left, right }) => right - left > 100);
  const first = await waitFor("the box with the focus is green", isGreen);
  await chrome.key("A", { code: 65, text: "A", shift: true, repeats: 1 });
  await chrome.key("Enter", { code: 13 });
  assert.deepEqual(await takeLog("the box gets the keys", 5), [
    "down a/A/Shift/New",
    "down a/A/Shift/Held",
    "up a/A/Shift",
    "down enter/-//New",
    "up enter/-/",
  ]);

  await chrome.key("Tab", tab);
  await chrome.key("Enter", { code: 13 });
  await chrome.key(" ", { code: 32, text: " " });
  assert.deepEqual(await takeLog("Tab, Enter and Space", 4), ["blur first", "focus second", "click Keyboard", "click Keyboard"]);
  const second = await waitFor("the second box is green", isGreen);
  assert.ok(second.top > first.top);

  // `last` is no tab stop, so only `Cmd.focus` and a click reach it. Tab goes on from its place.
  await chrome.key("End", { code: 35 });
  assert.deepEqual(await takeLog("Cmd.focus", 2), ["blur second", "focus last"]);
  await chrome.key("Tab", { ...tab, shift: true });
  await chrome.key("Tab", tab);
  assert.deepEqual(await takeLog("Tab goes around", 5), ["blur last", "focus second", "blur second", "focus first", "up tab/-/"]);
  assert.notEqual(await chrome.evaluate("document.activeElement.id"), "own");

  // A click gives the focus too, and it is not visible.
  await chrome.click({ x: second.left + 100, y: second.top + 20 });
  const click = await takeLog("a click", 3);
  // GPUI reports the focus when it draws, so a fast click can come before that.
  assert.deepEqual(click.filter((line) => line !== "click Mouse"), ["blur first", "focus second"]);
  assert.ok(click.includes("click Mouse"));
  await waitFor("no box is green", async () => !(await isGreen()));

  // While the question is open, no key reaches the app. The focus comes back after it.
  await chrome.evaluate("gpui4sTest.ask()");
  const { wait } = await findPrompt(chrome);
  assert.deepEqual(await takeLog("the question takes the focus", 1), ["blur second"]);
  for (const [key, options] of [["Enter", { code: 13 }], ["Tab", tab], ["End", { code: 35 }]]) await chrome.key(key, options);
  await chrome.nextFrames();
  assert.deepEqual(await eventLog(chrome), []);
  await chrome.click(wait);
  assert.deepEqual(await takeLog("the focus comes back", 1), ["focus second"]);
  await chrome.key("Enter", { code: 13 });
  assert.deepEqual(await takeLog("the keys work again", 1), ["click Keyboard"]);
  assert.deepEqual(await app.errors(), []);
  assertNoProblem(chrome);
}

/** The to-do list with the keyboard only. */
async function testTodoKeyboard(chrome, { todoJS }) {
  const app = await openApp(chrome, todoJS);
  await app.waitForTexts("12 of 12 open");
  const focusColor = [0x15, 0x65, 0xc0];
  // The border of the element with the focus. A row is wide and below the text field, and a button is not wide.
  const focusedRow = (what) =>
    waitFor(what, async () =>
      (await findBoxes(chrome, await chrome.screenshot(), focusColor)).find(({ left, right, top }) => right - left > 300 && top > 60),
    );
  // A person with a Korean keyboard types the title. The placeholder shows again when the text field is empty.
  await chrome.key("Tab", tab);
  for (const text of ["ㅇ", "우", "우유"]) await chrome.compose(text);
  await app.waitForTexts("우유", "12 of 12 open");
  await chrome.commit("우유");
  await chrome.key("Enter", { code: 13 });
  await app.waitForTexts("13 of 13 open", "우유", "New task");
  // "Add", and then the first row.
  await chrome.key("Tab", tab);
  await chrome.key("Tab", tab);
  const first = await focusedRow("the first row has the focus");
  await chrome.key("ArrowDown", { code: 40, repeats: 11 });
  const last = await waitFor("the last row comes into view", async () => {
    const row = await focusedRow("a row has the focus");
    return row.top > first.top + 200 && row;
  });
  await app.saveScreenshot("todo-keyboard");
  await chrome.key("ArrowDown", { code: 40 });
  await chrome.key("Delete", { code: 46 });
  await app.waitForTexts("12 of 12 open");
  assert.ok(!(await app.texts()).includes("Task 12"), "the last task had the focus");
  assert.ok(Math.abs((await focusedRow("the row above has the focus")).top - last.top) < 60);
  await chrome.key("Tab", tab);
  await chrome.key(" ", { code: 32, text: " " });
  await app.waitForTexts("11 of 12 open");
  assertNoProblem(chrome);
}

/** The page `?text` or `?text-slow`, with the keyboard in the text field. */
async function openTextField(chrome, url, before = "") {
  const app = await openApp(chrome, url, { labels: ["Copy", "Read"], before });
  const field = async () => {
    const [state] = await chrome.evaluate(`import("gpui4s-shim-web").then((shim) => shim.testFields())`);
    const [anchor, head, marked, ...text] = state.split("\n");
    return { text: text.join("\n"), anchor: Number(anchor), head: Number(head), marked };
  };
  const waitForField = async (text, { anchor, head = text.length, marked = "" } = {}) => {
    const expected = { text, anchor: anchor ?? head, head, marked };
    let shown;
    await waitFor(
      `the field has ${JSON.stringify(expected)}`,
      async () => JSON.stringify((shown = await field())) === JSON.stringify(expected),
      async () => JSON.stringify([shown, await eventLog(chrome), await app.errors()]),
    );
  };
  const waitForEvent = (line) =>
    waitFor(line, async () => (await eventLog(chrome)).at(-1) === line, async () => JSON.stringify(await eventLog(chrome)));
  await app.waitForTexts("Type here", "Model: ");
  await chrome.key("Tab", tab);
  return { ...app, waitForField, waitForEvent };
}

async function testTextField(chrome, { webTestJS }) {
  const app = await openTextField(chrome, `${webTestJS}?text`);
  await chrome.type("ab c");
  await app.waitForField("ab c");
  await app.waitForTexts("ab c", "Model: ab c");
  assert.deepEqual(await eventLog(chrome), ["text a", "text ab", "text ab ", "text ab c"]);
  await chrome.key("ArrowLeft", { code: 37 });
  await chrome.key("ArrowLeft", { code: 37, shift: true });
  await app.waitForField("ab c", { anchor: 3, head: 2 });
  await chrome.type("-");
  await app.waitForField("ab-c", { head: 3 });
  await chrome.key("Backspace", { code: 8 });
  await app.waitForField("abc", { head: 2 });

  // The unfinished Korean text shows, and `update` gets each step of it.
  await chrome.evaluate("void (gpui4sTest.events.length = 0)");
  for (const text of ["ㅎ", "하", "한"]) {
    await chrome.compose(text);
    await app.waitForField(`ab${text}c`, { head: 3, marked: text });
  }
  await app.waitForTexts("ab한c", "Model: ab한c");
  await app.saveScreenshot("text-field-ime");
  // The IME uses this Enter.
  await chrome.key("Enter", { code: 13 });
  await chrome.commit("한");
  await app.waitForField("ab한c", { head: 3 });
  await chrome.nextFrames();
  assert.deepEqual(await eventLog(chrome), ["text abㅎc", "text ab하c", "text ab한c"]);
  await chrome.key("Enter", { code: 13 });
  await app.waitForEvent("enter");

  // A click while the IME is not done keeps the text one time, and the next text goes to the new place.
  const area = await waitFor("the page shows the field", async () =>
    (await findBoxes(chrome, await chrome.screenshot(), [0xe3, 0xf2, 0xfd])).find(({ left, right }) => right - left > 200),
  );
  await chrome.compose("글");
  await app.waitForField("ab한글c", { head: 4, marked: "글" });
  // The IME does not end its text for this key, so the click must not select all.
  await chrome.pressWhileComposing("a", "KeyA");
  await chrome.click({ x: area.left + 2, y: (area.top + area.bottom) / 2 });
  await app.waitForField("ab한글c", { head: 0 });
  await chrome.nextFrames();
  // The browser ended its text of the IME too. Else it keeps the next key for the IME, and the key is lost.
  await chrome.type("z");
  await app.waitForField("zab한글c", { head: 1 });
  await chrome.key("Backspace", { code: 8 });
  await app.waitForField("ab한글c", { head: 0 });
  await chrome.compose("나");
  await app.waitForField("나ab한글c", { head: 1, marked: "나" });
  await chrome.commit("나");
  await app.waitForField("나ab한글c", { head: 1 });
  await app.waitForTexts("Model: 나ab한글c");

  // The field uses these keys itself, and 1 press is enough for them too.
  for (const name of ["a", "Process"]) {
    await chrome.key("ArrowRight", { code: 39 });
    await chrome.key("End", { code: 35 });
    await app.waitForField("나ab한글c");
    for (const text of ["ㄷ", "다"]) await chrome.compose(text);
    await chrome.endWithCommand("다", name, "KeyA");
    await app.waitForField("나ab한글c다", { anchor: 0, head: 7 });
    await chrome.key("End", { code: 35 });
    await chrome.key("Backspace", { code: 8 });
    await app.waitForField("나ab한글c");
  }

  // The mouse selects all with a move, and undo goes back step by step.
  const middle = (area.top + area.bottom) / 2;
  await chrome.mouse("mousePressed", { x: area.left + 2, y: middle });
  await chrome.drag({ x: area.right - 2, y: middle });
  await chrome.mouse("mouseReleased", { x: area.right - 2, y: middle });
  await app.waitForField("나ab한글c", { anchor: 0, head: 6 });
  await chrome.type("x");
  await app.waitForField("x");
  await chrome.key("z", { code: 90, command: true });
  await app.waitForField("나ab한글c", { anchor: 0, head: 6 });
  assert.deepEqual(await app.errors(), []);
  assertNoProblem(chrome);
}

/** Each change needs 20 ms in `update`, and the keys come much faster. */
async function testSlowTextField(chrome, { webTestJS }) {
  const app = await openTextField(chrome, `${webTestJS}?text-slow`);
  const text = "the quick brown fox jumps over the lazy dogs";
  await chrome.type(text);
  await app.waitForField(text.toUpperCase());
  await app.waitForTexts(`Model: ${text.toUpperCase()}`);
  assert.equal((await eventLog(chrome)).length, text.length);
  assertNoProblem(chrome);
}

/** Headless Chrome has an own clipboard, so the test does not change the one of the computer. */
async function testClipboard(chrome, { webTestJS }) {
  const selectAll = () => chrome.key("a", { code: 65, command: true });
  const copy = () => chrome.key("c", { code: 67, command: true, edits: ["copy"] });
  const cut = () => chrome.key("x", { code: 88, command: true, edits: ["cut"] });
  const paste = () => chrome.key("v", { code: 86, command: true, edits: ["paste"] });
  const useKeys = async (app) => {
    await chrome.type("한 a");
    await app.waitForField("한 a");
    await selectAll();
    await app.waitForField("한 a", { anchor: 0, head: 3 });
    await copy();
    await chrome.nextFrames();
    await chrome.key("ArrowRight", { code: 39 });
    await paste();
    await app.waitForField("한 a한 a");
    await selectAll();
    await app.waitForField("한 a한 a", { anchor: 0, head: 6 });
    await cut();
    await app.waitForField("");
    await chrome.nextFrames();
    await paste();
    await paste();
    await app.waitForField("한 a한 a한 a한 a");
  };

  await chrome.allowClipboard();
  const app = await openTextField(chrome, `${webTestJS}?text`);
  await useKeys(app);
  await app.click("Read");
  await app.waitForEvent("clipboard: text 한 a한 a");
  await app.click("Copy");
  await chrome.nextFrames();
  await app.click("Read");
  await app.waitForEvent("clipboard: text copy of 한 a한 a한 a한 a");
  assert.deepEqual(await app.errors(), []);
  assertNoProblem(chrome);

  // A page without HTTPS has no `navigator.clipboard`. Then the browser itself copies and cuts.
  const noClipboard = `Object.defineProperty(Navigator.prototype, "clipboard", { value: undefined });`;
  const plain = await openTextField(chrome, `${webTestJS}?text`, noClipboard);
  await useKeys(plain);
  await plain.click("Read");
  await plain.waitForEvent("clipboard: unavailable");
  await plain.click("Copy");
  const warnings = () => chrome.seen.console.filter((line) => line.includes("[gpui4s]"));
  await waitFor("the shim tells the developer about it", () => warnings().length > 0);
  assert.deepEqual(warnings(), ["[gpui4s] This page has no clipboard. A page needs HTTPS for it."]);
  assert.deepEqual(chrome.seen.exceptions, []);

  await chrome.denyClipboard();
  const denied = await openTextField(chrome, `${webTestJS}?text`);
  await denied.click("Read");
  await denied.waitForEvent("clipboard: denied");
  assert.deepEqual(await denied.errors(), []);
}

/** The page `?actions`: which keys call an action, and that the browser does nothing with them. */
async function testActions(chrome, { webTestJS }) {
  // The page keeps each key for which the browser does its own work, for example a search in the page.
  const before = `
    globalThis.browserKeys = [];
    window.addEventListener("keydown", (event) => setTimeout(() => {
      if (!event.defaultPrevented) browserKeys.push(event.key);
    }), { capture: true });`;
  const app = await openApp(chrome, `${webTestJS}?actions`, { before });
  await app.waitForTexts("Action test");
  const command = (key) => chrome.key(key, { code: key.toUpperCase().charCodeAt(0), command: true });
  const takeLog = async (what, count) => {
    await waitFor(what, async () => (await eventLog(chrome)).length >= count, async () => JSON.stringify(await eventLog(chrome)));
    await chrome.nextFrames();
    return chrome.evaluate("gpui4sTest.events.splice(0)");
  };
  const takeBrowserKeys = async () => {
    await chrome.nextFrames();
    return chrome.evaluate("browserKeys.splice(0)");
  };

  // Nothing has the focus.
  await command("s");
  await chrome.type("n");
  await chrome.key("?", { code: 191, text: "?", shift: true });
  await chrome.type("ㅎ");
  assert.deepEqual(await takeLog("4 actions with no focus", 4), ["save", "letter", "letter", "letter"]);
  assert.deepEqual(await takeBrowserKeys(), []);
  // The IME can also have text that goes nowhere.
  for (const name of ["s", "Process"]) {
    await chrome.compose("글");
    await chrome.endWithCommand("글", name, "KeyS");
    assert.deepEqual(await takeLog(`${name} with no focus`, 1), ["save"]);
  }

  // The field keeps its keys, and Command+S is none of them.
  await command("f");
  await chrome.nextFrames();
  await chrome.type("n?ㅎ");
  await command("s");
  await chrome.key("Enter", { code: 13 });
  assert.deepEqual(await takeLog("the field gets its text", 6), ["search", "text n", "text n?", "text n?ㅎ", "save", "letter"]);
  const keys = await takeBrowserKeys();
  assert.ok(!keys.includes("f") && !keys.includes("s"), `the browser used a key of an action: ${keys}`);

  // The IME keeps a key that does not end its text, also when the text ends later.
  for (const text of ["ㅎ", "하", "한"]) await chrome.compose(text);
  await command("s");
  await chrome.key("Enter", { code: 13 });
  await chrome.commit("한");
  await command("s");
  assert.deepEqual(await takeLog("the IME finishes", 4), ["text n?ㅎㅎ", "text n?ㅎ하", "text n?ㅎ한", "save"]);
  await chrome.compose("ㅋ");
  await command("s");
  await chrome.commit("ㅋ");
  assert.deepEqual(await takeLog("the key went up before the end", 1), ["text n?ㅎ한ㅋ"]);

  // A key with Command that ends the text calls its action 1 time, after the text. Firefox gives only its place.
  for (const [name, before] of [["s", "n?ㅎ한ㅋ"], ["Process", "n?ㅎ한ㅋ글"]]) {
    for (const text of ["ㄱ", "그", "글"]) await chrome.compose(text);
    await chrome.endWithCommand("글", name, "KeyS");
    const texts = ["ㄱ", "그", "글"].map((text) => `text ${before}${text}`);
    assert.deepEqual(await takeLog(`${name} ends the syllable`, 4), [...texts, "save"]);
  }
  // The person still holds the key while the next text starts and ends.
  await chrome.compose("ㅋ");
  await chrome.pressWhileComposing("s", "KeyS");
  await chrome.commit("ㅋ");
  await chrome.compose("ㅎ");
  await chrome.commit("ㅎ");
  assert.deepEqual(await takeLog("1 key gives 1 action", 3), ["text n?ㅎ한ㅋ글글ㅋ", "save", "text n?ㅎ한ㅋ글글ㅋㅎ"]);
  const endKeys = await takeBrowserKeys();
  assert.ok(!endKeys.includes("s"), `the browser used a key of an action: ${endKeys}`);

  // A text area of the page itself keeps its keys.
  await chrome.evaluate(`void (() => {
    globalThis.before = document.activeElement;
    const own = document.createElement("textarea");
    globalThis.ownKeys = [];
    own.addEventListener("keydown", (event) => ownKeys.push([event.key, event.isComposing]));
    document.body.append(own);
    own.focus();
  })()`);
  for (const text of ["ㄱ", "그", "글"]) await chrome.compose(text);
  await chrome.endWithCommand("글", "s", "KeyS");
  assert.deepEqual(await takeBrowserKeys(), ["s"]);
  assert.deepEqual(await chrome.evaluate("ownKeys"), [["s", true]]);
  assert.equal(await chrome.evaluate(`document.activeElement.value`), "글");
  await chrome.evaluate(`void (() => { document.activeElement.remove(); before.focus(); })()`);
  assert.deepEqual(await eventLog(chrome), []);

  // The element with the focus comes first, and Enter with an action clicks nothing.
  await chrome.key("Tab", tab);
  await command("s");
  await chrome.key("Enter", { code: 13 });
  await chrome.key(" ", { code: 32, text: " " });
  assert.deepEqual(await takeLog("the inner element", 3), ["save inner", "letter", "click"]);
  assert.deepEqual(await app.errors(), []);
  assertNoProblem(chrome);
}

/** The page `?list`: the rows near the view, and a text field that keeps its state far away from it. */
async function testVirtualList(chrome, { webTestJS }) {
  const app = await openApp(chrome, `${webTestJS}?list`);
  await app.waitForTexts("row 0", "row 1");
  const rows = () => chrome.evaluate("gpui4sTest.countRows()");
  const height = await chrome.evaluate("innerHeight");
  // The view, and 10 rows below it. The window can get its size after the first frame, so there can be 2 requests.
  const limit = Math.ceil(height / 40) + 21;
  const first = await rows();
  assert.ok(first > height / 40 && first <= limit, `the first view made ${first} rows, and the limit is ${limit}`);

  const waitForEvent = (line) =>
    waitFor(line, async () => (await eventLog(chrome)).at(-1) === line, async () => JSON.stringify(await eventLog(chrome)));
  const field = async (text) =>
    (await chrome.evaluate(`import("gpui4s-shim-web").then((shim) => shim.testFields())`)).find((state) =>
      state.split("\n").slice(3).join("\n") === text);
  await chrome.key("Tab", tab);
  await chrome.type("ab");
  await waitForEvent("text 0 ab");

  // Far away, the row 0 still has the focus, so it gets the keys and the text of the IME.
  const place = { x: 60, y: 100 };
  const before = await rows();
  await chrome.wheel(place, 50000 * 40);
  await app.waitForTexts("row 50000", "row 50003");
  const box = await waitFor("the row 50003 shows at its place", async () =>
    (await findBoxes(chrome, await chrome.screenshot(), green)).find(({ left, right }) => right - left > 100),
  );
  assert.equal(box.top, 3 * 40);
  assert.ok((await rows()) - before <= limit + 10, `the scroll made ${(await rows()) - before} rows`);
  assert.ok(!(await app.texts()).includes("row 1"));
  await app.saveScreenshot("virtual-list");
  await chrome.type("c");
  await waitForEvent("text 0 abc");
  for (const text of ["ㅎ", "하", "한"]) await chrome.compose(text);
  await waitForEvent("text 0 abc한");
  await chrome.wheel(place, -50000 * 40);
  await app.waitForTexts("row 0", "row 1");
  assert.equal((await field("abc한"))?.split("\n")[2], "한", "the text of the IME is still not finished");
  await chrome.commit("한");
  await waitFor("the IME finishes its text", async () => (await field("abc한"))?.split("\n")[2] === "");
  assert.deepEqual(await eventLog(chrome), ["text 0 a", "text 0 ab", "text 0 abc", "text 0 abcㅎ", "text 0 abc하", "text 0 abc한"]);

  // Tab goes through the rows, also to the ones that are below the view.
  for (let i = 0; i < 60; i++) await chrome.key("Tab", tab);
  await app.waitForTexts("row 60");
  await chrome.type("z");
  await waitForEvent("text 60 z");
  assert.deepEqual(await app.errors(), []);
  assertNoProblem(chrome);
}

/** The list of 100000 people, from the same source as on the desktop. */
async function testPeople(chrome, { peopleJS }) {
  const app = await openApp(chrome, peopleJS);
  const command = (key, code) => chrome.key(key, { code, command: true });
  await app.waitForTexts("100000 of 100000 people", "Ada Kim 1", "Search", "Note");
  await chrome.wheel({ x: 100, y: 300 }, 40 * 50000);
  await waitFor("the row 50001 shows", async () => (await app.texts()).some((text) => text.endsWith(" 50001")));
  await app.saveScreenshot("people");
  // The search field gets the focus with no click.
  await command("f", 70);
  await chrome.nextFrames();
  await chrome.type("하늘 park 21");
  await app.waitForTexts("하늘 Park 21");
  assert.ok(!(await app.texts()).includes("Ada Kim 1"));
  await chrome.key("Escape", { code: 27 });
  await app.waitForTexts("100000 of 100000 people", "Ada Kim 1");
  await command("Enter", 13);
  await app.waitForTexts("100001 of 100001 people", "New person 100001");
  // The first note after the search field is the one of the new person.
  await chrome.key("Tab", tab);
  for (const text of ["ㅎ", "하", "한"]) await chrome.compose(text);
  await app.waitForTexts("100001 of 100001 people", "한");
  await chrome.endWithCommand("한", "d", "KeyD");
  await app.waitForTexts("100000 of 100000 people", "Ada Kim 1");
  assert.ok(!(await app.texts()).includes("New person 100001"));
  assertNoProblem(chrome);
}

/** The page `?layers`. Its rows have 60 pixels, and each part has its own color. */
const layerColors = {
  popup: [0xff, 0xea, 0x00],
  blue: [0x29, 0x62, 0xff],
  menu: [0xc5, 0x11, 0x62],
  focusedItem: [0x64, 0xdd, 0x17],
  tooltip: [0xff, 0xab, 0x00],
  red: [0xd5, 0x00, 0x00],
  green: [0x00, 0xc8, 0x53],
  brown: [0x79, 0x55, 0x48],
  drag: [0xaa, 0x00, 0xff],
  target: [0x00, 0xb8, 0xd4],
  dragOver: [0xff, 0x6d, 0x00],
};

const openLayers = async (chrome, { webTestJS }) => {
  const app = await openApp(chrome, `${webTestJS}?layers`);
  await app.waitForTexts("Popup", "Menu", "Tip", "width 200");
  const boxes = async (color) => findBoxes(chrome, await chrome.screenshot(), layerColors[color]);
  /** The largest box with this color, because a letter can cut off small parts. */
  const boxOf = async (color) => (await boxes(color)).sort((a, b) => b.pixels - a.pixels)[0];
  return {
    ...app,
    boxes,
    boxOf,
    waitForBox: (color) => waitFor(`the page shows ${color}`, () => boxOf(color), async () => JSON.stringify(await eventLog(chrome))),
    waitForNone: (color) => waitFor(`${color} goes away`, async () => !(await boxOf(color))),
    waitForLog: async (...expected) => {
      await waitFor(`the log is ${expected}`, async () => (await eventLog(chrome)).length >= expected.length, async () => JSON.stringify(await eventLog(chrome)));
      await chrome.nextFrames();
      assert.deepEqual(await chrome.evaluate("gpui4sTest.events.splice(0)"), expected);
    },
  };
};

async function testPopups(chrome, urls) {
  const app = await openLayers(chrome, urls);

  // The popup is over the next rows, and the text field keeps the focus and its keys, also the ones of an IME.
  await chrome.click({ x: 20, y: 20 });
  await chrome.key("a", { text: "a" });
  await app.waitForLog("text a");
  await chrome.click({ x: 260, y: 20 });
  await app.waitForLog("toggle popup");
  const popup = await app.waitForBox("popup");
  // 4 pixels below the element that it is in, which is as high as the row.
  assert.deepEqual([popup.left, popup.top, popup.right, popup.bottom], [0, 64, 199, 163]);
  await app.saveScreenshot("popup");
  await chrome.key("b", { text: "b" });
  for (const text of ["ㅎ", "하", "한"]) await chrome.compose(text);
  await app.waitForTexts("Search for ab한");
  // The first Escape belongs to the IME, so the popup stays.
  await chrome.commit("한");
  await app.waitForLog("text ab", "text abㅎ", "text ab하", "text ab한");
  assert.ok(await app.boxOf("popup"));
  await chrome.key("Escape", { code: 27 });
  await app.waitForLog("close popup");
  await app.waitForNone("popup");
  // Korean text with no mark, as macOS types it.
  await chrome.type("글");
  await app.waitForLog("text ab한글");

  // A menu takes the focus. Its keys send no message.
  await chrome.click({ x: 20, y: 80 });
  await app.waitForLog("toggle menu");
  await app.waitForBox("menu");
  const first = await app.waitForBox("focusedItem");
  await chrome.key("ArrowDown", { code: 40 });
  await waitFor("the second item has the focus", async () => (await app.boxOf("focusedItem"))?.top === first.top + 30);
  await app.saveScreenshot("menu");
  await chrome.key("Enter", { code: 13 });
  await app.waitForLog("pick Second");
  await app.waitForNone("menu");
  // The button has the focus again, so Enter opens the menu.
  await chrome.key("Enter", { code: 13 });
  await app.waitForLog("toggle menu");
  await app.waitForBox("menu");
  await chrome.click({ x: 700, y: 600 });
  await app.waitForLog("close menu");
  await app.waitForNone("menu");

  await chrome.mouse("mouseMoved", { x: 160, y: 80 });
  await app.waitForBox("tooltip");
  await app.waitForTexts("A tooltip");
  await app.saveScreenshot("tooltip");
  await chrome.mouse("mouseMoved", { x: 700, y: 600 });
  await app.waitForNone("tooltip");
  await app.waitForLog();
  assert.deepEqual(await app.errors(), []);
  assertNoProblem(chrome);
}

async function testMotion(chrome, urls) {
  const app = await openLayers(chrome, urls);
  const redBox = async () => (await app.boxes("red")).find(({ top }) => top === 120);
  assert.equal((await redBox()).left, 120);
  // The green box changes its width with no message.
  const widths = new Set();
  await waitFor("the animation shows many widths", async () => {
    const box = (await app.boxes("green")).find(({ top }) => top === 180);
    const width = box.right + 1;
    assert.ok(width >= 39 && width <= 301, `the width is ${width}`);
    return widths.add(width).size > 5;
  });
  await chrome.click({ x: 20, y: 140 });
  const places = [];
  await waitFor("the red box is at its new place", async () => {
    places.push((await redBox()).left);
    return places.at(-1) === 520;
  }, () => places.join());
  assert.deepEqual(places, [...places].sort((a, b) => a - b), "the box moves in one direction");
  assert.ok(places.some((place) => place > 121 && place < 519), `the box jumps: ${places}`);
  await app.waitForLog("move box");
  assert.deepEqual(await app.errors(), []);
  assertNoProblem(chrome);
}

async function testCanvas(chrome, urls) {
  const app = await openLayers(chrome, urls);
  // The canvas starts at 120, 240.
  const inCanvas = async (color) =>
    (await app.boxes(color))
      .filter(({ top, left, pixels }) => top >= 240 && top < 360 && left >= 120 && pixels > 50)
      .map(({ left, top, right, bottom, pixels }) => ({ box: [left - 120, top - 240, right - 119, bottom - 239], pixels }));
  const isNear = (actual, expected) => actual.length === 1 && actual[0].box.every((value, i) => Math.abs(value - expected[i]) <= 1);
  const check = async (color, box, pixels) => {
    const shown = await inCanvas(color);
    assert.ok(isNear(shown, box), `${color}: ${JSON.stringify(shown)}, and not ${box}`);
    assert.ok(Math.abs(shown[0].pixels - pixels) < pixels * 0.1, `${color} has ${shown[0].pixels} pixels, and not ${pixels}`);
  };
  await app.saveScreenshot("canvas");
  await check("blue", [170, 0, 200, 20], 600);
  await check("red", [10, 10, 50, 50], 800);
  await check("green", [60, 20, 120, 50], (Math.PI * 900) / 2);
  await check("brown", [10, 75, 130, 85], 1200);
  // The left and the right edge of each text, from the place 160 of the canvas. A text has edges in mixed colors.
  const ink = await findBoxes(chrome, await chrome.screenshot(), [0xff, 0x00, 0xff], 100);
  const edges = [20, 44, 68].map((line) => {
    const letters = ink.filter(({ top }) => top >= 240 + line && top < 264 + line);
    return [Math.min(...letters.map(({ left }) => left)) - 280, Math.max(...letters.map(({ right }) => right)) - 279];
  });
  const [[startLeft, startRight], [centerLeft, centerRight], [endLeft, endRight]] = edges;
  const textWidth = startRight - startLeft;
  assert.ok(textWidth > 12 && startLeft >= 0 && startLeft <= 3, `the text starts at its place: ${edges}`);
  assert.ok(Math.abs(centerLeft + centerRight) <= 2, `the center of the text is at its place: ${edges}`);
  assert.ok(endRight <= 0 && endRight >= -3 && endLeft < -12, `the text ends at its place: ${edges}`);
  await chrome.click({ x: 20, y: 260 });
  await app.waitForTexts("width 300");
  await check("blue", [270, 0, 300, 20], 600);
  await app.waitForLog("resize canvas");
  assert.deepEqual(await app.errors(), []);
  assertNoProblem(chrome);
}

async function testDragDrop(chrome, urls) {
  const app = await openLayers(chrome, urls);
  // The row starts at 380. The target has its left edge at 320.
  const start = { x: 20, y: 400 };
  const over = { x: 400, y: 412 };
  const press = async (from, to) => {
    await chrome.mouse("mouseMoved", from);
    await chrome.mouse("mousePressed", from);
    await chrome.drag({ x: from.x + 10, y: from.y });
    await chrome.drag(to);
    await chrome.nextFrames();
  };
  await press(start, over);
  await app.waitForBox("dragOver");
  assert.ok(!(await app.boxOf("target")));
  assert.equal((await app.texts()).filter((text) => text === "Drag").length, 2, "a copy shows at the mouse");
  await app.saveScreenshot("drag");
  await chrome.mouse("mouseReleased", over);
  await app.waitForLog("drop 값 at 400,320");
  await app.waitForBox("target");
  assert.equal((await app.texts()).filter((text) => text === "Drag").length, 1);

  // Another kind has no effect.
  await press({ x: 140, y: 400 }, over);
  assert.ok(!(await app.boxOf("dragOver")));
  await chrome.mouse("mouseReleased", over);
  // Escape ends a drag.
  await press(start, over);
  await app.waitForBox("dragOver");
  await chrome.key("Escape", { code: 27 });
  await app.waitForBox("target");
  await chrome.mouse("mouseReleased", over);
  // Also a drop outside of the page ends it.
  await press(start, { x: 700, y: 600 });
  await chrome.mouse("mouseReleased", { x: 700, y: 600 });
  await app.waitForLog();
  assert.deepEqual(await app.errors(), []);
  assertNoProblem(chrome);
}

/** The board, from the same source as on the desktop. */
async function testBoard(chrome, { boardJS }) {
  const app = await openApp(chrome, boardJS);
  await app.waitForTexts("To do (3)", "Doing (1)", "Done (1)", "그림 그리기");
  // The place of the first card is known from the layout. The page is 800 pixels wide.
  const card = { x: 50, y: 125 };
  const done = { x: 700, y: 350 };
  await chrome.mouse("mouseMoved", card);
  await chrome.mouse("mousePressed", card);
  await chrome.drag({ x: card.x + 10, y: card.y });
  await chrome.drag(done);
  await chrome.nextFrames();
  await app.saveScreenshot("board-drag");
  await chrome.mouse("mouseReleased", done);
  await app.waitForTexts("To do (2)", "Doing (1)", "Done (2)");

  // The keyboard: the field, "Add" and the menu button of the first card.
  for (let i = 0; i < 3; i++) await chrome.key("Tab", tab);
  await chrome.key("Enter", { code: 13 });
  await app.waitForTexts("Move to Doing", "Move to Done", "Important", "Remove");
  await app.saveScreenshot("board-menu");
  await chrome.key("Enter", { code: 13 });
  await app.waitForTexts("To do (1)", "Doing (2)", "Done (2)");
  assert.ok(!(await app.texts()).includes("Move to Doing"));
  // The button of the moved card has the focus. The third item makes the card important, and its color moves.
  await chrome.key("Enter", { code: 13 });
  await app.waitForTexts("Move to To do");
  for (let i = 0; i < 2; i++) await chrome.key("ArrowDown", { code: 40 });
  await chrome.key("Enter", { code: 13 });
  await waitFor("the card has its new color", async () =>
    (await findBoxes(chrome, await chrome.screenshot(), [0xff, 0xe0, 0x82])).some(({ pixels }) => pixels > 1000),
  );
  // The bars of the chart, from the left: 1, 2 and 2 cards.
  const heights = [];
  for (const color of [[0xef, 0x6c, 0x00], [0x6a, 0x1b, 0x9a], green]) {
    const [bar] = (await findBoxes(chrome, await chrome.screenshot(), color)).filter(({ pixels }) => pixels > 500);
    heights.push(bar.bottom - bar.top + 1);
  }
  assert.ok(Math.abs(heights[1] - 2 * heights[0]) <= 2 && heights[1] === heights[2], `the bars have ${heights}`);
  await app.saveScreenshot("board");
  assertNoProblem(chrome);
}

/** 30 x 20 pixels in one color (0x00bfa5). */
const picture = "iVBORw0KGgoAAAANSUhEUgAAAB4AAAAUCAIAAAAVyRqTAAAAHklEQVR42mNg2L+UVmjU6FGjR40eNXrU6FGjh6LRACNfQo6g8LeKAAAAAElFTkSuQmCC";

/** The page `?images`. Each image has its own colors. */
async function testImages(chrome, { webTestJS }) {
  await writeFile(path.join(folders.webTestJS, "picture.png"), Buffer.from(picture, "base64"));
  const app = await openApp(chrome, `${webTestJS}?images`);
  await app.waitForTexts("Image test", "Clicks: 0");
  const sizesOf = async (color) =>
    (await findBoxes(chrome, await chrome.screenshot(), color)).map(({ left, right, top, bottom }) => [
      right - left + 1,
      bottom - top + 1,
    ]);
  // The pixels at the edge of a scaled image are a mix of 2 colors, so a size can be 1 pixel smaller.
  const isLike = (size, expected) => size.every((value, i) => expected[i] - value === 0 || expected[i] - value === 1);
  const waitForSizes = async (what, color, expected) => {
    let sizes = [];
    await waitFor(
      what,
      async () => {
        sizes = await sizesOf(color);
        return sizes.length === expected.length && sizes.every((size, i) => isLike(size, expected[i]));
      },
      async () => JSON.stringify({ sizes, expected, errors: await app.errors() }),
    );
  };
  // From the top down: the own size, `Fill`, `Cover` (which cuts off the red part), `None` (which starts at the left),
  // `Contain` and `ScaleDown`. The gray one has no color.
  await waitForSizes("the PNG shows its red part", red, [[10, 20], [10, 40], [10, 20], [10, 20], [10, 20]]);
  const blue = [[30, 20], [30, 40], [40, 40], [10, 20], [30, 20], [30, 20]];
  await waitForSizes("the PNG shows its blue part", [0x29, 0x62, 0xff], blue);
  await waitForSizes("img shows an SVG with its own colors", [0xff, 0x6d, 0x00], [[30, 20]]);
  await waitForSizes("svg has the text color of the element", [0x00, 0xc8, 0x53], [[30, 30]]);
  await waitForSizes("svg has the text color of the element around it", [0xc5, 0x11, 0x62], [[26, 26]]);
  await waitForSizes("img loads an address", [0x00, 0xbf, 0xa5], [[30, 20]]);

  // The 2 images that cannot show each give 1 error, also after more frames.
  await waitFor("onError gets the 2 images", async () => (await app.errors()).length >= 2);
  const [icon] = await findBoxes(chrome, await chrome.screenshot(), [0x00, 0xc8, 0x53]);
  await chrome.click(middleOf(icon));
  await app.waitForTexts("Clicks: 1");
  await waitForSizes("svg has the hover color", [0xaa, 0x00, 0xff], [[30, 30]]);
  const errors = (await app.errors()).sort();
  assert.equal(errors.length, 2, errors.join("\n"));
  assert.match(errors[0], /^The Jpeg image with 3 bytes cannot show: /);
  assert.match(errors[1], /^The image http:.*\/absent.png cannot show: .*404/);
  await app.saveScreenshot("images");
  assertNoProblem(chrome);
}

/** The picture and the icons of the to-do list, in the pixels. */
async function testTodoImages(chrome, { todoJS }) {
  const app = await openApp(chrome, todoJS);
  await app.waitForTexts("12 of 12 open");
  // The first and the last band of the picture. They are 32 pixels wide, except for the round corners.
  for (const color of [[0x43, 0xa0, 0x47], [0x1b, 0x5e, 0x20]]) {
    await waitFor("the picture shows", async () =>
      (await findBoxes(chrome, await chrome.screenshot(), color)).some(({ left, right }) => right - left > 15 && right - left < 32),
    );
  }
  // The icon is at the left side of its button, after the border and the padding. It is thin, so many of its pixels are a
  // mix of the text color and the background.
  const button = await waitFor("the page shows the buttons of a task", async () =>
    (await findBoxes(chrome, await chrome.screenshot(), [0xe0, 0xe0, 0xe0])).find(({ left, right }) => right - left > 40),
  );
  const inIcon = async (color) =>
    (await findBoxes(chrome, await chrome.screenshot(), color, 70))
      .filter(({ left, right, top, bottom }) => left >= button.left + 8 && right < button.left + 24 && top > button.top && bottom < button.bottom)
      .reduce((sum, { pixels }) => sum + pixels, 0);
  const ink = [0x21, 0x21, 0x21];
  const hoverInk = [0x15, 0x65, 0xc0];
  await waitFor("the icon has the text color", async () => (await inIcon(ink)) > 10);
  assert.equal(await inIcon(hoverInk), 0);
  await chrome.mouse("mouseMoved", middleOf(button));
  await waitFor("the icon gets the hover color", async () => (await inIcon(hoverInk)) > 10);
  await app.saveScreenshot("todo-images");
  assert.equal((await chrome.evaluate(`import("gpui4s-shim-web").then((shim) => shim.testDrawnImages().length)`)), 4);
  assertNoProblem(chrome);
}

async function testErrors(chrome, { webTestJS }) {
  await openApp(chrome, `${webTestJS}?checks`);
  const log = await waitFor("the page has the results", async () => {
    const lines = await chrome.evaluate("globalThis.gpui4sTest?.log ?? []");
    return lines.length >= 9 && lines;
  });
  assert.deepEqual(log, [
    "apply: NotRunning",
    "start: BatchRejected(reason = The node 9 does not exist)",
    "start: OK",
    "start: AlreadyStarted",
    "apply: BatchRejected(reason = The node 9 does not exist)",
    "apply: OK",
    "panic: 1",
    "apply: Panicked",
    "start: Panicked",
  ]);

  // A panic while an app runs, and while the page asks.
  const app = await openApp(chrome, webTestJS, { labels: testButtons });
  await app.click("Save");
  await waitFor("the page gets the listener", async () => (await app.asks()) === 1);
  await app.click("Panic");
  await waitFor("onError gets the panic", async () => (await app.errors()).length > 0);
  assert.deepEqual(await app.errors(), ["The backend stopped a panic"]);
  assert.equal(await app.asks(), 0);
}

async function testStartFailed(chrome, { webTestJS }) {
  const firstError = async (app) => {
    await waitFor("onError gets a problem", async () => (await app.errors()).length > 0);
    // A second event would come soon after the first one.
    await new Promise((resolve) => setTimeout(resolve, 700));
    const errors = await app.errors();
    assert.equal(errors.length, 1, errors.join("\n"));
    return errors[0];
  };
  const font = await openApp(chrome, `${webTestJS}?broken-font`);
  assert.match(await firstError(font), /^The font did not load: /);

  const noGraphics = `
    Object.defineProperty(Navigator.prototype, "gpu", { value: undefined });
    HTMLCanvasElement.prototype.getContext = () => null;`;
  const graphics = await openApp(chrome, webTestJS, { before: noGraphics });
  assert.match(await firstError(graphics), /^The window 1 did not open: browser graphics are unavailable/);
}

const noMenus = "This platform has no menu bar, so the menus of the app do not show";
const oneWindow = "This platform allows only 1 window, so the extra windows of the app do not open";

const pressCommand = (chrome, key) => chrome.key(key, { code: key.toUpperCase().charCodeAt(0), command: true });

/** Waits for the lines that the test app wrote, and takes them away. */
const waitForEvents = async (chrome, ...expected) => assert.deepEqual(await takeEvents(chrome, expected.length), expected);

async function takeEvents(chrome, count) {
  const events = () => chrome.evaluate("gpui4sTest.events");
  await waitFor(`the log has ${count} lines`, async () => (await events()).length >= count, async () => JSON.stringify(await events()));
  await chrome.nextFrames();
  return chrome.evaluate("gpui4sTest.events.splice(0)");
}

/** Calls `use` with a new folder for files, and removes the folder after it. */
async function withFolder(use) {
  const folder = await mkdtemp(path.join(os.tmpdir(), "gpui4s-browser-files-"));
  try {
    await use(folder);
  } finally {
    await rm(folder, { recursive: true, force: true });
  }
}

/** The next file chooser. The browser opens it only for a click or a key. */
async function nextChooser(chrome) {
  await waitFor("the file chooser opens", () => chrome.seen.choosers.length > 0);
  return chrome.seen.choosers.shift();
}

const dropFiles = async (chrome, place, files) => {
  const data = { items: [], files, dragOperationsMask: 1 };
  for (const type of ["dragEnter", "dragOver", "drop"]) await chrome.dropFiles(type, place, data);
};

/** A download has a different name until it is complete. */
const waitForDownload = (folder, name) =>
  waitFor(
    `the download ${name}`,
    async () => (await readdir(folder)).includes(name) && (await readFile(path.join(folder, name), "utf8")),
    async () => JSON.stringify(await readdir(folder)),
  );

/** The page `?missing`: 2 dialogs answer at once, and the menus and a second window give 1 error at their first use. */
async function testMissing(chrome, { webTestJS }) {
  const app = await openApp(chrome, `${webTestJS}?missing`);
  await app.waitForTexts("Missing test 0");
  // The app starts with the standard menus.
  assert.deepEqual(await app.errors(), []);

  await pressCommand(chrome, "d");
  await waitForEvents(chrome, "folders Left(Unavailable)");
  await pressCommand(chrome, "s");
  await waitForEvents(chrome, "save Left(Unavailable)");
  assert.deepEqual(await app.errors(), []);

  for (const count of [1, 2]) {
    await pressCommand(chrome, "m");
    await waitForEvents(chrome, `menus ${count}`);
    assert.deepEqual(await app.errors(), [noMenus]);
  }
  // Each window gives its message, so the model has no window that does not exist.
  for (const _ of [1, 2]) {
    await pressCommand(chrome, "e");
    await waitForEvents(chrome, "closed 0");
    assert.deepEqual(await app.errors(), [noMenus, oneWindow]);
  }
  await pressCommand(chrome, "m");
  await app.waitForTexts("Missing test 3");
  assert.equal(await app.canvasCount(), 1);
  assert.equal(chrome.seen.loads, 1);
  assertNoProblem(chrome);
}

/** The page `?files`: the file chooser and each kind of read. */
const testChooser = (chrome, { webTestJS }) =>
  withFolder(async (folder) => {
    const [korean, large, gone, changed] = ["한글 파일 1.txt", "large file.bin", "gone.txt", "changed.txt"].map((name) => path.join(folder, name));
    await writeFile(korean, "하나\n둘");
    // It has 3 GB with no content on the disk, and Chrome cannot read it as a whole.
    const size = 3 * 1024 ** 3;
    await writeFile(large, "");
    await truncate(large, size);
    for (const file of [gone, changed]) await writeFile(file, "abc");

    await chrome.interceptFileChooser({ cancels: false });
    const app = await openApp(chrome, `${webTestJS}?files`);
    await app.waitForTexts("File test");
    // The app asks for files at its start, with no click before.
    await waitForEvents(chrome, "open NotAllowed");
    assert.equal(chrome.seen.choosers.length, 0);

    await pressCommand(chrome, "e");
    const chooser = await nextChooser(chrome);
    assert.equal(chooser.mode, "selectMultiple");
    // The app works while the file chooser is open.
    await pressCommand(chrome, "k");
    await waitForEvents(chrome, "click");
    await chrome.selectFiles(chooser, [korean, large]);
    await waitForEvents(chrome, `opened 한글 파일 1.txt|10|File large file.bin|${size}|File`);

    await pressCommand(chrome, "l");
    await waitForEvents(chrome, "error large file.bin: TooLarge(size = 3221225472, limit = 10)", "read 한글 파일 1.txt: 하나\n둘");
    await pressCommand(chrome, "r");
    await waitForEvents(chrome, "error large file.bin: TooLarge(size = 3221225472, limit = 67108864)", "read 한글 파일 1.txt: 하나\n둘");
    // The last 4 bytes of each file, which can arrive in each order. They have a line break and 1 Korean syllable of 3 bytes.
    await pressCommand(chrome, "b");
    assert.deepEqual((await takeEvents(chrome, 2)).sort(), ["read large file.bin: \0\0\0\0", "read 한글 파일 1.txt: \n둘"]);

    await pressCommand(chrome, "e");
    await chrome.selectFiles(await nextChooser(chrome), [gone, changed]);
    await waitForEvents(chrome, "opened gone.txt|3|File changed.txt|3|File");
    await rm(gone);
    await writeFile(changed, "abcdef");
    await pressCommand(chrome, "r");
    const unreadable = (await takeEvents(chrome, 2)).map((line) => line.split(":")[0]).sort();
    assert.deepEqual(unreadable, ["unreadable changed.txt", "unreadable gone.txt"]);

    // 1 click or key opens 1 file chooser.
    await pressCommand(chrome, "d");
    await waitForEvents(chrome, "open NotAllowed");
    await chrome.selectFiles(await nextChooser(chrome), [korean]);
    await waitForEvents(chrome, "opened 한글 파일 1.txt|10|File");

    await chrome.interceptFileChooser({ cancels: true });
    await pressCommand(chrome, "e");
    await waitForEvents(chrome, "cancelled");
    assert.deepEqual(await app.errors(), []);
    assertNoProblem(chrome);
  });

/** The page `?files`: a drop of files and of a folder, and a download. */
const testDropAndSave = (chrome, { webTestJS }) =>
  withFolder(async (folder) => {
    const file = path.join(folder, "한글 파일 1.txt");
    const directory = path.join(folder, "새 폴더");
    const downloads = path.join(folder, "downloads");
    await writeFile(file, "하나");
    await mkdir(directory);
    await mkdir(downloads);
    const app = await openApp(chrome, `${webTestJS}?files`);
    await app.waitForTexts("File test");
    await waitForEvents(chrome, "open NotAllowed");
    const boxes = async (color) => (await findBoxes(chrome, await chrome.screenshot(), color)).filter(({ pixels }) => pixels > 1000);
    const [target] = await waitFor("the target shows", async () => { const found = await boxes(green); return found.length === 1 && found; });
    const place = { x: target.left + 20, y: target.top + 20 };
    const data = { items: [], files: [file], dragOperationsMask: 1 };

    // The target has another color while files are over it.
    await chrome.dropFiles("dragEnter", { x: 600, y: 400 }, data);
    await chrome.dropFiles("dragOver", place, data);
    await waitFor("the target is red", async () => (await boxes(red)).length === 1);
    await chrome.dropFiles("dragOver", { x: 600, y: 400 }, data);
    await waitFor("the target is green again", async () => (await boxes(green)).length === 1);
    // A drop beside the target gives no message, and the page stays.
    await chrome.dropFiles("drop", { x: 600, y: 400 }, data);

    await dropFiles(chrome, place, [file, directory]);
    await waitForEvents(chrome, "dropped 한글 파일 1.txt|6|File 새 폴더|0|Folder");
    await waitFor("the target is green after the drop", async () => (await boxes(green)).length === 1);
    await pressCommand(chrome, "r");
    await waitForEvents(chrome, "error 새 폴더: IsFolder", "read 한글 파일 1.txt: 하나");

    await chrome.allowDownloads(downloads);
    await pressCommand(chrome, "s");
    await waitForEvents(chrome, "saved Downloading(name = 한글 목록 1.txt)");
    assert.equal(await waitForDownload(downloads, "한글 목록 1.txt"), "하나\n둘");
    assert.equal(chrome.seen.loads, 1);
    assert.deepEqual(await app.errors(), []);
    assertNoProblem(chrome);
  });

/** The example with dialogs, menus and files from outside, from the same source as on the desktop. */
const testFiles = (chrome, { filesJS }) =>
  withFolder(async (folder) => {
    const [korean, english] = ["한글 파일.txt", "two words.txt"].map((name) => path.join(folder, name));
    await writeFile(korean, "하나\n둘\n셋");
    await writeFile(english, "one\n");
    const downloads = path.join(folder, "downloads");
    await mkdir(downloads);
    await chrome.allowDownloads(downloads);
    await chrome.interceptFileChooser({ cancels: false });
    const app = await openApp(chrome, filesJS);
    await app.waitForTexts("Name of the list", "No files yet", "Drop text files here");
    const command = (key) => pressCommand(chrome, key);

    // A click on the button "Open" opens the file chooser too.
    await chrome.click({ x: 40, y: 75 });
    await chrome.selectFiles(await nextChooser(chrome), [korean]);
    await app.waitForTexts("Files: 1", "한글 파일.txt: 3 lines");
    await dropFiles(chrome, { x: 200, y: 300 }, [english, downloads]);
    await app.waitForTexts("Files: 3", "한글 파일.txt: 3 lines", "two words.txt: 1 line", "downloads: a folder");
    await app.saveScreenshot("files");

    // The keys of the actions take nothing from the text field and from the IME.
    await chrome.click({ x: 100, y: 36 });
    await chrome.type("os");
    await app.waitForTexts("os");
    for (const text of ["ㅎ", "하", "한"]) await chrome.compose(text);
    await command("o");
    await chrome.nextFrames();
    await app.waitForTexts("os한", "Files: 3");
    assert.equal(chrome.seen.choosers.length, 0);
    // 1 press finishes the syllable and saves the file with the whole name.
    await chrome.endWithCommand("한", "s", "KeyS");
    await app.waitForTexts("os한", "The browser downloads: os한.txt");
    const saved = "os한\n한글 파일.txt: 3 lines\ntwo words.txt: 1 line\ndownloads: a folder\n";
    assert.equal(await waitForDownload(downloads, "os한.txt"), saved);

    await chrome.interceptFileChooser({ cancels: true });
    await command("o");
    await app.waitForTexts("Open: cancelled");
    assert.deepEqual(chrome.seen.console.filter((line) => line.includes("[gpui4s]")), [`[gpui4s] ${noMenus}`]);
    assert.deepEqual(chrome.seen.exceptions, []);
  });

/** The example with more windows. A browser has only 1, so "Open" gives 1 line in the console, and the list works. */
async function testNotes(chrome, { notesJS }) {
  const app = await openApp(chrome, notesJS);
  const lines = () => chrome.seen.console.filter((line) => line.includes("[gpui4s]"));
  await app.waitForTexts("Notes: 3, open: 0", "[ ] 한글 메모");
  // The buttons "New", "Open 1" and "Open 2".
  await chrome.key("Tab", tab);
  for (const _ of [1, 2]) {
    await chrome.key("Tab", tab);
    await chrome.key("Enter", { code: 13 });
    await waitFor("the page tells the developer about it", () => lines().length === 2);
    await chrome.nextFrames();
  }
  for (const _ of [1, 2]) await chrome.key("Tab", { ...tab, shift: true });
  await chrome.key("Enter", { code: 13 });
  await app.waitForTexts("Notes: 4, open: 0", "[ ] New note");
  assert.deepEqual(lines(), [noMenus, oneWindow].map((line) => `[gpui4s] ${line}`));
  assert.deepEqual(chrome.seen.exceptions, []);
}

const tests = [
  ["counter: the clicks change the window, and the page never asks before it closes", testCounter],
  ["counter: it also works with WebGL2 in a browser without WebGPU", testWebGl],
  ["effects: a Future changes the window, and the browser asks while Save runs", testEffects],
  ["IO: each result of many effects changes the window, and Korean text shows", testResults],
  ["the browser asks before the tab closes only while marked work runs, and the app continues", testBeforeUnload],
  ["Cmd.quit, its question and Cmd.quitNow end the app", testQuit],
  ["to-do list: hover, active, cursor, scroll and the mouse events change the window", testTodo],
  ["each mouse event arrives, all moves of a frame give one view, and a question stops them", testMouse],
  ["each key event and each change of the focus arrives, and Tab stays in the app", testKeys],
  ["to-do list: it works with the keyboard only", testTodoKeyboard],
  ["text field: the keys, the mouse, unfinished Korean text and undo work", testTextField],
  ["text field: fast typing loses no character while update is slow", testSlowTextField],
  ["text field and commands: copy, cut and paste work, also with no clipboard or no permission", testClipboard],
  ["key bindings: the nearest element gets the action, a text field and the IME keep their keys, and Command+S ends a syllable", testActions],
  ["virtual list: 100000 rows, only the ones near the view are made, and a used row keeps its field", testVirtualList],
  ["people: a search, a new person and a removed person with the keyboard, in a list of 100000 rows", testPeople],
  ["popup, menu and tooltip: they show over the other elements, and a text field and the IME keep their keys", testPopups],
  ["transition and animation: the pixels move, and the app gets no message", testMotion],
  ["canvas: a rectangle, 2 filled paths, a line and a text show, and a new size draws again", testCanvas],
  ["drag and drop: a copy follows the mouse, and only a drop on the right kind gives a message", testDragDrop],
  ["board: a card moves with the mouse and with the keyboard, and the chart shows it", testBoard],
  ["a feature that a browser does not have gives its typed error: the menus, a second window and the dialogs for a path", testMissing],
  ["file chooser: files, a cancel, a large file, a part and each error arrive, and the app works meanwhile", testChooser],
  ["dropped files and a folder arrive, and a saved file is a download with its Korean name", testDropAndSave],
  ["files: open, drop and save work, and the keys take nothing from a text field and the IME", testFiles],
  ["notes: a second window gives 1 line in the console, and the list continues to work", testNotes],
  ["img and svg show their colors and sizes, and an image that cannot show gives 1 error", testImages],
  ["to-do list: the picture and the icons show, and an icon has the color of its button", testTodoImages],
  ["each wrong call and a Rust panic give a typed error", testErrors],
  ["a browser without graphics and a broken font give StartFailed one time", testStartFailed],
];

/** Each test has its own Chrome. With too many for the processors, a page needs longer than the time limit. */
const testsAtOnce = os.availableParallelism();

/** `Promise.allSettled` for `run` of each item, with at most `limit` runs at once. */
async function settleAll(items, limit, run) {
  const results = [];
  const rest = items.entries();
  const work = async () => {
    for (const [index, item] of rest) [results[index]] = await Promise.allSettled([run(item)]);
  };
  await Promise.all(Array.from({ length: limit }, work));
  return results;
}

const servers = await Promise.all(
  Object.entries(folders).map(async ([app, folder]) => [app, await startServer(folder)]),
);
try {
  const urls = Object.fromEntries(servers.map(([app, { origin }]) => [app, `${origin}/`]));
  const results = await settleAll(tests, testsAtOnce, async ([, run]) => {
    const chrome = await startChrome();
    try {
      await run(chrome, urls);
    } finally {
      await chrome.close();
    }
  });
  results.forEach(({ status, reason }, index) => {
    console.log(`${status === "fulfilled" ? "ok" : "FAILED"} [${output}] ${tests[index][0]}`);
    if (reason) console.log(reason.stack);
  });
  process.exitCode = results.every(({ status }) => status === "fulfilled") ? 0 : 1;
} finally {
  servers.forEach(([, server]) => server.close());
}
