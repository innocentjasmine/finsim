import type { TraceResponse } from "@/api/types";
import type { TraceQuery } from "@/features/traces/useTransferTrace";

/** The state of a trace query that has its answer. */
export function loadedTrace(data: TraceResponse): TraceQuery {
  return {
    data,
    error: null,
    errorUpdateCount: 0,
    failureCount: 0,
    isFetching: false,
    isPending: false,
    refetch: () => Promise.reject(new Error("not expected")),
  };
}
