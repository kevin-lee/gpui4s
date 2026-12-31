// Files of a browser: the file chooser, and the files that a person drops on the page. A page gets a `File`
// object with a name, a size and the content, and no path. The shim gives Scala an ID for each one, and Scala
// asks for the object when it reads the content.

/** The files by their ID. A `File` holds no content in memory, so they stay as long as the page. */
const files = new Map();
let lastId = 0;

/** Safari can forget an element that nothing holds, and then no event comes. */
const openInputs = new Set();

/** `[id, name, size, isFolder]`. A browser gives a folder a size that means nothing. */
const keep = (file, isFolder) => {
  files.set(++lastId, file);
  return [lastId, file.name, isFolder ? 0 : file.size, isFolder];
};

export const fileOf = (id) => files.get(id);

/**
 * Opens the file chooser. `onDone` gets one call: with a list of files, with `null` for a cancel, or with
 * the name and the message of an error. The call can come before this function returns.
 *
 * `showPicker` gives an error when the last click or key was too long ago. The older `click` does nothing then.
 */
export const chooseFiles = (many, onDone) => {
  const input = document.createElement("input");
  input.type = "file";
  input.multiple = many;
  const done = (result, ...error) => {
    if (openInputs.delete(input)) onDone(result, ...error);
  };
  input.addEventListener("cancel", () => done(null));
  input.addEventListener("change", () => done([...input.files].map((file) => keep(file, false))));
  openInputs.add(input);
  try {
    input.showPicker();
  } catch (error) {
    done(null, error.name, error.message);
  }
};

/**
 * Tells about files from another app over the canvas. `onDrag` gets the name of the event, the place in the
 * canvas, and the files for `drop`. GPUI already stops the default of the browser, which opens the file.
 *
 * Returns the function that ends it.
 */
export const listenToFileDrags = (onDrag) => {
  const listen = (event) => {
    if (!(event.target instanceof HTMLCanvasElement) || !event.dataTransfer?.types.includes("Files")) return;
    // The list of the browser is empty after this event.
    const dropped = event.type === "drop" ? [...event.dataTransfer.items] : [];
    const found = dropped.flatMap((item) => {
      if (item.kind !== "file") return [];
      const entry = item.webkitGetAsEntry();
      const isFolder = entry?.isDirectory ?? false;
      // A browser can give no `File` for a folder. Nothing reads a folder, so its name is enough.
      const file = item.getAsFile() ?? (isFolder ? entry : null);
      return file ? [keep(file, isFolder)] : [];
    });
    onDrag(event.type, event.offsetX, event.offsetY, found);
  };
  const names = ["dragenter", "dragover", "dragleave", "drop"];
  for (const name of names) document.body.addEventListener(name, listen);
  return () => names.forEach((name) => document.body.removeEventListener(name, listen));
};
