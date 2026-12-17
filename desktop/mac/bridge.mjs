import { credentials, discoveryStatus, pair, savedPairing, savePhone, tailAddress } from "../plugin/pairing.mjs";
import { invoke } from "../plugin/rpc.mjs";

function load() {
  try {
    return savedPairing();
  } catch (error) {
    if (error.code === "ENOENT") return null;
    throw error;
  }
}

function publicPhone({ ip, name, id }) {
  if (!tailAddress(ip) || typeof name !== "string" || (id != null && typeof id !== "string")) {
    throw new Error("Invalid phone");
  }
  return { ip, name, id };
}

function failure(error) {
  if (error.cause === "refused") return "refused";
  if (["ECONNREFUSED", "ECONNRESET", "ENETUNREACH", "EHOSTUNREACH", "ETIMEDOUT", "ABORT_ERR", "EPIPE"]
    .includes(error.code)) return "unreachable";
  return "failed";
}

async function handle({ action, phone: selected, code, replace }) {
  if (!["discover", "status", "pair"].includes(action)) return { state: "failed" };
  const record = load();
  const previous = record ? publicPhone(record.phone) : undefined;
  if (action === "pair") {
    if (typeof code !== "string" || !/^[0-9]{6}$/.test(code)) return { state: "failed" };
    selected = publicPhone(selected);
    // Only replace the phone that the owner confirmed in the dialog.
    if (previous && (previous.id !== replace?.id || previous.ip !== replace?.ip)) {
      return { state: "failed", phone: previous };
    }
  }

  const network = discoveryStatus();
  const phones = network?.running ? network.phones : [];
  const info = { phone: previous, phones };
  const target = action === "pair" ? selected : previous;
  if (!network && (action === "discover" || !target || target.id)) return { ...info, state: "unavailable" };
  if (network && !network.running) return { ...info, state: "offline" };
  if (action === "discover" || !target) return { ...info, state: previous ? "paired" : "unpaired" };

  const phone = target.id ? phones.find(p => p.id === target.id) : target;
  if (!phone || (action === "pair" && phone.ip !== target.ip)) return { ...info, state: "unreachable" };
  try {
    if (action === "pair") {
      const paired = await pair(phone, code);
      // Another client can finish pairing while the phone verifies the code.
      if (load()?.key !== record?.key) return { ...info, state: "failed" };
      savePhone(paired);
      return { state: "paired", phone, phones };
    }

    const reply = await invoke(credentials({ ...record, phone }), "status");
    return { state: reply.result?.connected === true ? "ready" : "failed", phone, phones };
  } catch (error) {
    return { ...info, state: failure(error) };
  }
}

async function run() {
  try {
    if (process.argv.length !== 2 || process.stdin.isTTY) return { state: "failed" };
    let input = "";
    process.stdin.setEncoding("utf8");
    for await (const chunk of process.stdin) {
      input += chunk;
      if (input.length > 4096) return { state: "failed" };
    }
    return await handle(JSON.parse(input));
  } catch {
    return { state: "failed" };
  }
}

process.stdout.write(JSON.stringify(await run()) + "\n");
