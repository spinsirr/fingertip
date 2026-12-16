import { expect, test } from "bun:test";
import { errorText, PhoneError, toolError } from "../src/errors.ts";

test("error text puts the next step after the first line and keeps the candidates", () => {
  expect(errorText("ambiguous", '2 nodes match "Settings".\n[6] TextView "Settings"\n[7] Button "Settings" (click)')).toBe(
    'ambiguous: 2 nodes match "Settings". Tap one of these by id:\n[6] TextView "Settings"\n[7] Button "Settings" (click)',
  );
  expect(errorText("no_phone", "No phone is connected.")).toBe(
    "no_phone: No phone is connected. Call phone_status. Ask the owner to pair a new phone locally on the Mac or open Fingertip on a paired phone.",
  );
  expect(errorText("blocked_app", "支付宝 is blocked on this phone.")).toBe(
    "blocked_app: 支付宝 is blocked on this phone. Press home, or ask the user to do this step.",
  );
  expect(errorText("busy", "Another agent controls this phone.")).toBe(
    "busy: Another agent controls this phone. Stop. Wait for the other agent to release the phone before you try again. Do not retry automatically.",
  );
  // A code from a newer phone app has no next step here, but still shows.
  expect(errorText("brand_new", "Something new.")).toBe("brand_new: Something new.");
});

test("tool errors are isError results; other errors are internal", () => {
  expect(toolError(new PhoneError("stale_node", "Node 4 is not in the latest tree."))).toEqual({
    isError: true,
    content: [
      { type: "text", text: "stale_node: Node 4 is not in the latest tree. Read the tree again with phone_ui_tree and use a new id." },
    ],
  });
  expect(toolError(new Error("bad reply")).content).toEqual([
    { type: "text", text: "internal: bad reply Tell the user: this is a bug in Fingertip." },
  ]);
});

test("a privacy refusal never suggests switching tools or trying again", () => {
  expect(errorText("sensitive", "Protected.")).toContain("Stop. Leave this step to the owner.");
  expect(errorText("declined", "No permission.")).toContain("Stop. Do not retry");
});
