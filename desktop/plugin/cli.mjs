#!/usr/bin/env node
import { createInterface } from "node:readline/promises";
import { Writable } from "node:stream";
import { discover, pair, savePhone, tailAddress } from "./pairing.mjs";
import { connection } from "./transport.mjs";
import { commandFor, invoke } from "./rpc.mjs";

async function pairPhone() {
  if (process.argv.length !== 3 || process.argv[2] !== "pair" || !process.stdin.isTTY || !process.stdout.isTTY) {
    console.error("Run fingertip pair in your own interactive terminal. Never pass a pairing code as an argument.");
    process.exitCode = 1;
    return;
  }
  const phones = discover();
  let hidden = false;
  const output = new Writable({ write(chunk, _, done) { if (!hidden) process.stdout.write(chunk); done(); } });
  const rl = createInterface({ input: process.stdin, output, terminal: true, historySize: 0 });
  try {
    console.log("On Android, open Fingertip and tap Pair a computer.");
    phones.forEach(({name, ip}, i) => console.log("  " + (i + 1) + ". " + name + " (" + ip + ")"));
    if (phones.length) console.log("  0. Enter phone address manually");
    else console.log("No online Android devices found. Check the Tailscale CLI or use the address shown on your phone.");
    const choice = phones.length ? (await rl.question("Select a phone: ")).trim() : "0";
    let phone = phones[Number(choice) - 1];
    if (choice === "0") {
      const address = (await rl.question("Phone Tailscale IPv4 or MCP URL: ")).trim();
      const ip = address.match(/^http:\/\/([0-9.]+):8766\/mcp$/)?.[1] ?? address;
      if (!tailAddress(ip)) throw new Error("Invalid address");
      phone = { name: "Android", ip };
    }
    if (!phone) throw new Error("Choose a listed device");
    process.stdout.write("Six-digit code (hidden): ");
    hidden = true;
    const code = (await rl.question("")).trim().replaceAll(" ", "");
    console.log();
    const record = await pair(phone, code);
    savePhone(record);
    console.log("Paired with " + phone.name + ". Run fingertip status or restart your MCP client.");
  } finally {
    rl.close();
  }
}
const usage = `Usage:
  fingertip pair
  fingertip status | tools | apps | release
  fingertip tree [--bounds]
  fingertip tap --id <node> | tap --text <label>
  fingertip scroll <up|down|left|right>
  fingertip back | home
  fingertip call <method> [json-object | -]
  fingertip mcp

Use - to read a JSON object from stdin. Never send secrets or pairing codes as arguments.`;

async function readArgs(raw) {
  if (raw === "-") {
    raw = "";
    process.stdin.setEncoding("utf8");
    for await (const chunk of process.stdin) {
      raw += chunk;
      if (raw.length > 65536) throw new Error("Too large");
    }
  }
  const args = JSON.parse(raw ?? "{}");
  if (!args || typeof args !== "object" || Array.isArray(args) || Buffer.byteLength(JSON.stringify(args)) > 64000) {
    throw new Error("Invalid object");
  }
  return args;
}

const [command, ...params] = process.argv.slice(2);
async function main() {
  if (!command || command === "--help" || command === "-h") return console.log(usage);
  if (command === "pair") return pairPhone();
  if (command === "mcp" && !params.length) {
    const { relay } = await import("./stdio.mjs");
    return relay(connection(process.env), process.stdin, process.stdout);
  }
  let request;
  try {
    request = commandFor(command, params);
    if (command === "call") request.args = await readArgs(params[1]);
  } catch {
    console.error(usage);
    process.exitCode = 2;
    return;
  }
  const reply = await invoke(connection(process.env), request.method, request.args);
  console.log(JSON.stringify(reply.error ?? reply.result, null, 2));
  if (reply.error) process.exitCode = 1;
}

main().catch(error => {
  if (error.cause === "rpc-unavailable") {
    console.error("The phone has no /rpc endpoint. Update Fingertip on Android to 1.2 or later.");
  } else console.error(command === "pair"
    ? "Pairing failed. Check Tailscale, the selected phone and the code in Fingertip."
    : "Check Tailscale, paired access or your manual token. Check the phone before repeating an action.");
  process.exitCode = 1;
});
