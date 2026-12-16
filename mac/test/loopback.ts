import type { Tailnet } from "../src/tailnet.ts";

export const network: Tailnet = {
  host: "127.0.0.1",
  dnsName: "mac.test.ts.net",
  async check(address) {
    return address === null || address === "127.0.0.1";
  },
};
