import { config } from "./config.ts";

/**
 * Moves the vehicle evenly between two messages of the app. The app sends the position in the workout, and this only
 * follows it (VIEW-5). It never drives backwards.
 */
export class Motion {
  m = 0;
  /** Meters per second. */
  speed = 0;
  private toldM: number | null = null;
  private ageS = 0;
  private isMoving = false;
  private normal: number = config.speedMps;

  tell(m: number, moving: boolean, normalSpeed: number) {
    if (this.toldM === null) {
      this.m = m;
      this.speed = moving ? normalSpeed : 0;
    }
    this.toldM = m;
    this.isMoving = moving;
    this.normal = normalSpeed;
    this.ageS = 0;
  }

  update(seconds: number) {
    if (this.toldM === null || seconds <= 0) return;
    this.ageS += seconds;
    const target = this.toldM + (this.isMoving ? this.normal * Math.min(this.ageS, 1) : 0);
    const gap = target - this.m;
    if (Math.abs(gap) > config.motion.jumpBeyondM) {
      this.m = target;
      this.speed = this.isMoving ? this.normal : 0;
      return;
    }
    // The vehicle rolls on a little after a pause, and then waits until the workout has caught up.
    const wanted = this.isMoving ? this.normal * (1 + Math.min(0.8, Math.max(-0.6, gap / this.normal))) : 0;
    const most = (this.normal / config.motion.easeSeconds) * seconds;
    this.speed += Math.min(most, Math.max(-most, wanted - this.speed));
    this.m += this.speed * seconds;
  }
}
