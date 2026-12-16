import { isIPv4 } from "node:net";
import { z } from "zod";

function directName(dnsName: string, suffix: string): boolean {
  const [name] = dnsName.split(".");
  return !!name && /^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$/.test(name) && dnsName === `${name}.${suffix}`;
}

const node = z.object({
  DNSName: z.string().transform((name) => name.toLowerCase().replace(/\.$/, "")),
  TailscaleIPs: z.array(z.string()).nullable(),
  InNetworkMap: z.boolean(),
  ShareeNode: z.boolean().optional(),
  AltSharerUserID: z.number().optional(),
  Expired: z.boolean().optional(),
});
const status = z.object({
  BackendState: z.literal("Running"),
  CurrentTailnet: z.object({
    StableID: z.string().min(1),
    MagicDNSEnabled: z.literal(true),
    MagicDNSSuffix: z.string().toLowerCase().refine((s) => directName(s, "ts.net")),
  }),
  Self: node,
  Peer: z.record(z.string(), node).nullable(),
});

function tailscaleIPv4(ip: string): boolean {
  const second = Number(ip.split(".")[1]);
  return isIPv4(ip) && ip.startsWith("100.") && second >= 64 && second <= 127;
}

function member(device: z.infer<typeof node>, suffix: string): boolean {
  if (!device.InNetworkMap || device.Expired || device.ShareeNode || device.AltSharerUserID) return false;
  return directName(device.DNSName, suffix);
}

function parseStatus(raw: unknown) {
  const parsed = status.safeParse(raw);
  if (!parsed.success) throw new Error("Cannot verify Tailscale status. Check Tailscale and MagicDNS.");
  const { Self, CurrentTailnet, Peer } = parsed.data;
  const host = Self.TailscaleIPs?.find(tailscaleIPv4);
  if (!host || !member(Self, CurrentTailnet.MagicDNSSuffix)) throw new Error("Cannot verify this computer on Tailscale.");
  return { host, dnsName: Self.DNSName, id: CurrentTailnet.StableID, suffix: CurrentTailnet.MagicDNSSuffix, peers: Peer };
}

export async function readStatus(bin: string): Promise<unknown> {
  const proc = Bun.spawn([bin, "status", "--json"], { stdout: "pipe", stderr: "ignore", timeout: 5000 });
  const [exit, output] = await Promise.all([proc.exited, new Response(proc.stdout).text()]);
  if (exit !== 0) throw new Error("Tailscale status failed. Check that Tailscale is running.");
  try {
    return JSON.parse(output);
  } catch {
    throw new Error("Tailscale returned invalid status data.");
  }
}

export async function bindTailnet(read: () => Promise<unknown>) {
  // Each token belongs to this server instance. Never carry tokens across a profile change.
  const { host, dnsName, id } = parseStatus(await read());
  // Concurrent connections and heartbeats share one CLI call. Never reuse a completed result.
  let pending: Promise<ReturnType<typeof parseStatus>> | undefined;
  return {
    host,
    dnsName,
    async check(address: string | null): Promise<boolean> {
      if (address !== null && (!tailscaleIPv4(address) || address === host)) return false;
      pending ??= read().then(parseStatus).finally(() => { pending = undefined; });
      const current = await pending;
      if (current.id !== id || current.host !== host || current.dnsName !== dnsName) {
        throw new Error("The Tailscale network or computer changed. Restart Fingertip.");
      }
      if (address === null) return true;
      // AllowedIPs can include routed subnets. Only use the node's own addresses.
      const matches = Object.values(current.peers ?? {}).filter((peer) => peer.TailscaleIPs?.includes(address));
      return matches.length === 1 && member(matches[0]!, current.suffix);
    },
  };
}

export type Tailnet = Awaited<ReturnType<typeof bindTailnet>>;
