const EVERY = 15;

/** Measures how long the graphics chip takes for a picture, for one in 15, where the browser can say it. */
export class GpuClock {
  private readonly gl: WebGL2RenderingContext;
  private readonly kind: { TIME_ELAPSED_EXT: number; GPU_DISJOINT_EXT: number } | null;
  private running: WebGLQuery | null = null;
  private waiting: WebGLQuery | null = null;
  private pictures = 0;
  private sumMs = 0;
  private count = 0;

  constructor(gl: WebGL2RenderingContext) {
    this.gl = gl;
    this.kind = gl.getExtension("EXT_disjoint_timer_query_webgl2");
  }

  begin() {
    const { gl, kind } = this;
    if (!kind) return;
    if (this.waiting && gl.getQueryParameter(this.waiting, gl.QUERY_RESULT_AVAILABLE)) {
      if (!gl.getParameter(kind.GPU_DISJOINT_EXT)) {
        this.sumMs += gl.getQueryParameter(this.waiting, gl.QUERY_RESULT) / 1e6;
        this.count++;
      }
      gl.deleteQuery(this.waiting);
      this.waiting = null;
    }
    if (this.waiting || ++this.pictures % EVERY !== 0) return;
    this.running = gl.createQuery();
    if (this.running) gl.beginQuery(kind.TIME_ELAPSED_EXT, this.running);
  }

  end() {
    if (!this.running) return;
    this.gl.endQuery(this.kind!.TIME_ELAPSED_EXT);
    this.waiting = this.running;
    this.running = null;
  }

  /** The average since the last call. */
  take(): number | null {
    const average = this.count > 0 ? Math.round((this.sumMs / this.count) * 10) / 10 : null;
    this.sumMs = this.count = 0;
    return average;
  }
}
