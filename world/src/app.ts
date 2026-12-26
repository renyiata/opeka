import { config } from "./config.ts";
import type { FromView, ToView } from "./messages.ts";
import { type Models, readModels } from "./models.ts";
import { View } from "./view.ts";
import modelsUrl from "../models/models.glb?url";

/** The page inside the app. WorldView.kt puts `opeka` there, for this page only. */
declare global {
  interface Window {
    opeka: { postMessage(message: string): void; onmessage: ((event: MessageEvent<string>) => void) | null };
  }
}

const app = window.opeka;
let hasFailed = false;
function send(message: FromView) {
  if (hasFailed) return;
  hasFailed = message.type === "error";
  app.postMessage(JSON.stringify(message));
}
addEventListener("error", () => send({ type: "error", reason: "script" }));
addEventListener("unhandledrejection", () => send({ type: "error", reason: "script" }));

const canvas = document.getElementById("view") as HTMLCanvasElement;
function start(models: Models): View | null {
  try {
    return new View(canvas, models, send);
  } catch {
    send({ type: "error", reason: "no_graphics" });
    return null;
  }
}

// From the app itself, like the page. A failure is reported as "script" above.
const view = start(readModels(await (await fetch(modelsUrl)).arrayBuffer()));
if (view) {
  // Below the tablet's own resolution (VIEW-14). The size of the canvas and not of the window: only the canvas is seen.
  const resize = () => {
    const [width, height] = [canvas.clientWidth, canvas.clientHeight];
    view.resize(width, height, Math.min(devicePixelRatio, config.mostPixels / Math.max(width, height, 1)));
  };
  new ResizeObserver(resize).observe(canvas);
  resize();
  document.addEventListener("visibilitychange", () => view.rest());
  app.onmessage = (event) => view.receive(JSON.parse(event.data) as ToView);
  const loop = (now: number) => {
    if (hasFailed) return;
    view.frame(now);
    requestAnimationFrame(loop);
  };
  requestAnimationFrame(loop);
  send({ type: "ready" });
}
