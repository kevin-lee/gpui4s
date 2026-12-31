// Keys with Command that come while the Input Method Editor (IME) has text that is not finished, for example
// Command+S during a Korean syllable. Control is the Command key on the other systems.
//
// Chrome and Firefox end the syllable directly after the `keydown`, and do not send the key again. (Safari on macOS
// ends it before the key, so it needs nothing.) The shim cannot use the key during the composition: Chrome gives the
// same syllable again after the key, so it would be in the text 2 times. And in Firefox the key has only the name
// `Process`, which GPUI drops. So the page holds the key, and sends it again when the text is finished. GPUI then
// gets it as a key with no composition.
//
// When the IME does not end its text for the key, the page forgets the key. So the IME decides.

/** GPUI gives its invisible text area no name. Another text area of the page keeps its keys. */
const isOfGpui = (target) =>
  target instanceof HTMLTextAreaElement && target.parentElement === document.body && target.style.opacity === "0";

/**
 * `nameOf` gives the name of a key that the page must hold, or `undefined`. Its arguments are `key`, `code`,
 * `metaKey`, `ctrlKey`, `altKey` and `shiftKey` of the event.
 *
 * Returns the function that ends it.
 */
export const holdKeys = (nameOf) => {
  let held;
  const forget = () => {
    held = undefined;
  };
  const press = (event) => {
    forget();
    if (!event.isComposing || !isOfGpui(event.target)) return;
    const { target, code, metaKey, ctrlKey, altKey, shiftKey } = event;
    const key = nameOf(event.key, code, metaKey, ctrlKey, altKey, shiftKey);
    if (key === undefined) return;
    held = { target, options: { key, code, metaKey, ctrlKey, altKey, shiftKey, bubbles: true, cancelable: true } };
    event.preventDefault();
    event.stopPropagation();
  };
  // GPUI listens on the text area, so it has the finished text before this function runs.
  const release = () => {
    // `press` gets this key too, and then it forgets the held one.
    held?.target.dispatchEvent(new KeyboardEvent("keydown", held.options));
  };
  // The browser ends the text before all of these. If one comes first, the text ends for another reason.
  const listeners = [["keydown", press], ["keyup", forget], ["pointerdown", forget]];
  for (const [name, listener] of listeners) globalThis.addEventListener(name, listener, { capture: true });
  globalThis.addEventListener("compositionend", release);
  return () => {
    for (const [name, listener] of listeners) globalThis.removeEventListener(name, listener, { capture: true });
    globalThis.removeEventListener("compositionend", release);
  };
};
