import type { NetworkMode } from "@tanstack/react-query";
import type { ConnectionMode } from "@/api/types";

/**
 * Demo runs in the browser and needs no network. A Demo change that waited for it would be paused before
 * it is bound to the current state, and would run after a reset. Live changes wait for the connection.
 */
export function mutationNetworkMode(mode: ConnectionMode): NetworkMode {
  return mode === "demo" ? "always" : "online";
}
