import { expect, test } from "bun:test";
import { bindTailnet, readStatus } from "../src/tailnet.ts";

const mac = "100.64.0.10";
const phone = "100.127.1.20";
const routed = "100.99.1.11";
const peer = {
  InNetworkMap: true,
  DNSName: "phone.example.ts.net.",
  TailscaleIPs: [phone],
  AllowedIPs: [phone + "/32", routed + "/32", "192.168.1.0/24"],
};
const status = {
  BackendState: "Running",
  CurrentTailnet: { StableID: "example", MagicDNSEnabled: true, MagicDNSSuffix: "example.ts.net" },
  Self: { InNetworkMap: true, DNSName: "Mac.example.ts.net.", TailscaleIPs: [mac] },
  Peer: { phone: peer },
};

test("only the assigned address of a current, unshared peer on this tailnet passes", async () => {
  let current: unknown = status;
  const network = await bindTailnet(async () => current);
  expect(network.host).toBe(mac);
  expect(network.dnsName).toBe("mac.example.ts.net");
  expect(await network.check(phone)).toBe(true);
  for (const ip of [mac, routed, "192.168.1.2", "127.0.0.1", "100.64.0.45"]) {
    expect(await network.check(ip)).toBe(false);
  }
  for (const change of [
    { ShareeNode: true },
    { AltSharerUserID: 42 },
    { InNetworkMap: false },
    { Expired: true },
    { DNSName: "phone.other.ts.net." },
    { DNSName: "phone.other.example.ts.net." },
    { DNSName: "phone.notexample.ts.net." },
    { DNSName: "-phone.example.ts.net." },
  ]) {
    current = { ...status, Peer: { phone: { ...peer, ...change } } };
    expect(await network.check(phone)).toBe(false);
  }
  current = { ...status, Peer: { phone: peer, other: peer } };
  expect(await network.check(phone)).toBe(false);
});

test("a different profile, missing status or an invalid Mac address stops both pairing and admission", async () => {
  let current: unknown = status;
  const network = await bindTailnet(async () => current);
  for (current of [
    { ...status, CurrentTailnet: { ...status.CurrentTailnet, StableID: "other" } },
    { ...status, CurrentTailnet: { ...status.CurrentTailnet, MagicDNSEnabled: false } },
    { ...status, Self: { ...status.Self, DNSName: "mac.other.ts.net" } },
    { ...status, Self: { ...status.Self, TailscaleIPs: ["100.64.0.11"] } },
    { ...status, Self: { ...status.Self, TailscaleIPs: ["127.0.0.1"] } },
    { ...status, BackendState: "Stopped" },
    null,
  ]) {
    await expect(network.check(null)).rejects.toThrow();
    await expect(network.check(phone)).rejects.toThrow();
  }
  await expect(readStatus("/usr/bin/false")).rejects.toThrow("Tailscale status failed");
  await expect(readStatus("/usr/bin/true")).rejects.toThrow("invalid status data");
});
