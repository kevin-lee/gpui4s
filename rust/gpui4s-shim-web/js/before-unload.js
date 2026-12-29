// The question of the browser before a tab closes or loads again. The browser shows its own text, and
// only after the person used the page. The page does not learn the answer.

const ask = (event) => {
  event.preventDefault();
  // Browsers from before the current standard need it.
  event.returnValue = true;
};

/** A second call with the same value changes nothing, because the listener is always the same function. */
export const askBeforeUnload = (asks) => {
  if (asks) globalThis.addEventListener("beforeunload", ask);
  else globalThis.removeEventListener("beforeunload", ask);
};
