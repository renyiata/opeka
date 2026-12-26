/** Vite turns it into the address of the file. */
declare module "*.glb?url" {
  const url: string;
  export default url;
}
