// A small web server for the pages of the web spike. It needs no npm package.
//
// Start it for a person:  node server.mjs <folder of the page> [port]
import { createReadStream } from "node:fs";
import { stat } from "node:fs/promises";
import http from "node:http";
import path from "node:path";
import { pathToFileURL } from "node:url";

const contentTypes = new Map([
  [".html", "text/html; charset=utf-8"],
  [".js", "text/javascript"],
  [".mjs", "text/javascript"],
  [".map", "application/json"],
  [".wasm", "application/wasm"],
]);

/** Serves the files of `folder` on `127.0.0.1`. The port 0 selects a free port. */
export async function startServer(folder, port = 0) {
  const root = path.resolve(folder);
  const server = http.createServer(async (request, response) => {
    try {
      const name = decodeURIComponent(new URL(request.url, "http://localhost").pathname);
      const file = path.join(root, name.endsWith("/") ? `${name}index.html` : name);
      const inside = file.startsWith(root + path.sep);
      if (!inside || !(await stat(file)).isFile()) throw new Error("not a file of the page");
      const contentType = contentTypes.get(path.extname(file)) ?? "application/octet-stream";
      response.writeHead(200, { "content-type": contentType, "cache-control": "no-store" });
      createReadStream(file).pipe(response);
    } catch {
      response.writeHead(404).end();
    }
  });
  await new Promise((resolve, reject) => {
    server.once("error", reject);
    server.listen(port, "127.0.0.1", resolve);
  });
  return {
    origin: `http://127.0.0.1:${server.address().port}`,
    close: () => {
      server.close();
      server.closeAllConnections();
    },
  };
}

if (import.meta.url === pathToFileURL(process.argv[1]).href) {
  const [folder, port] = process.argv.slice(2);
  const server = await startServer(folder, Number(port ?? 8080));
  console.log(`The page is at ${server.origin}/ (stop with Ctrl+C)`);
}
