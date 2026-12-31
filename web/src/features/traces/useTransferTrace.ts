import { useQuery, type UseQueryResult } from "@tanstack/react-query";
import { useFinSimApi } from "@/api/FinSimApiContext";
import type { ConnectionMode, TraceResponse, TransferResponse } from "@/api/types";

export type TraceQuery = Pick<
  UseQueryResult<TraceResponse>,
  "data" | "error" | "errorUpdateCount" | "failureCount" | "isFetching" | "isPending" | "refetch"
>;

/** The trace of a transfer. After a state change, its known events stay until the new ones arrive. */
export function useTransferTrace(mode: ConnectionMode, transfer: TransferResponse | null) {
  const { api, apiBaseUrl } = useFinSimApi(mode);
  const scope = ["trace", mode, apiBaseUrl, transfer?.transactionId];
  return useQuery({
    queryKey: [...scope, transfer?.state],
    queryFn: () => api.getTrace(transfer!.transactionId),
    enabled: Boolean(transfer?.transactionId),
    placeholderData: (known: TraceResponse | undefined, previous) =>
      scope.every((part, index) => previous?.queryKey[index] === part) ? known : undefined,
  });
}
