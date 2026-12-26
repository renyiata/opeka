import { type Models, readModels } from "../src/models.ts";
import url from "../models/models.glb?url";

/** At once, so that a screenshot waits for the models. */
export function loadModels(): Models {
  const request = new XMLHttpRequest();
  request.open("GET", url, false);
  request.overrideMimeType("text/plain; charset=x-user-defined");
  request.send();
  return readModels(Uint8Array.from(request.responseText, (letter) => letter.charCodeAt(0) & 255).buffer);
}
