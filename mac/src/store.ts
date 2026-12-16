import { chmodSync, existsSync, mkdirSync, readFileSync, renameSync, writeFileSync } from "node:fs";
import { join } from "node:path";
import { z } from "zod";

const deviceSchema = z.object({
  deviceId: z.string(),
  secret: z.string(),
  deviceName: z.string(),
  model: z.string(),
  androidSdk: z.number(),
  pairedAt: z.string(),
});
const fileSchema = z.object({ devices: z.array(deviceSchema) });

export type Device = z.infer<typeof deviceSchema>;

/** Paired devices in `<dir>/devices.json` (file 0600, dir 0700). */
export class DeviceStore {
  readonly dir: string;
  private readonly file: string;
  private devices: Device[];

  constructor(dir: string) {
    this.dir = dir;
    this.file = join(dir, "devices.json");
    mkdirSync(dir, { recursive: true, mode: 0o700 });
    chmodSync(dir, 0o700);
    this.devices = existsSync(this.file)
      ? fileSchema.parse(JSON.parse(readFileSync(this.file, "utf8"))).devices
      : [];
  }

  list(): Device[] {
    return [...this.devices];
  }

  get(deviceId: string): Device | undefined {
    return this.devices.find((d) => d.deviceId === deviceId);
  }

  add(device: Device): void {
    this.devices.push(device);
    this.save();
  }

  remove(deviceId: string): boolean {
    const before = this.devices.length;
    this.devices = this.devices.filter((d) => d.deviceId !== deviceId);
    if (this.devices.length === before) return false;
    this.save();
    return true;
  }

  private save(): void {
    const tmp = `${this.file}.tmp`;
    writeFileSync(tmp, JSON.stringify({ devices: this.devices }, null, 2), { mode: 0o600 });
    renameSync(tmp, this.file);
    chmodSync(this.file, 0o600);
  }
}
