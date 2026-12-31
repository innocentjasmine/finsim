import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Building2, Globe, Plus, UserPlus } from "lucide-react";
import { useEffect, useLayoutEffect, useRef, useState } from "react";
import { getStoredOperatorToken } from "@/api/client";
import { useFinSimApi } from "@/api/FinSimApiContext";
import { formatMutationError, isOperatorGuardError } from "@/api/readOnlyGuard";
import type { Capability, ConnectionMode, InstitutionType } from "@/api/types";
import {
  MutationAlert,
  mutationError,
  type MutationError,
} from "@/components/shared/MutationAlert";
import { SyntheticBadge } from "@/components/shared/StateBadge";
import { useToast } from "@/components/shared/Toast";
import { cn } from "@/lib/utils";
import { mutationNetworkMode } from "@/lib/mutationNetworkMode";

interface NetworkViewProps {
  mode: ConnectionMode;
  networkId: string;
  onSelectNetwork?: (networkId: string) => void;
  onOpenLiveAuth?: () => void;
}

/** The capabilities the form offers. The API has more, which the directory marks. */
const ALL_CAPABILITIES: Capability[] = [
  "ACCOUNT_DEBIT",
  "ACCOUNT_CREDIT",
  "STATUS_QUERY",
];

export function NetworkView({
  mode: propMode,
  networkId,
  onSelectNetwork,
  onOpenLiveAuth,
}: NetworkViewProps) {
  const { api, mode, apiBaseUrl } = useFinSimApi(propMode);
  const defaultBaseUrl = mode === "live" ? "http://bank-c:9003" : "http://localhost:9003";
  const queryClient = useQueryClient();
  const { showToast } = useToast();

  const [id, setId] = useState("bank-c");
  const [name, setName] = useState("Synthetic Bank C");
  const [type, setType] = useState<InstitutionType>("BANK");
  const [baseUrl, setBaseUrl] = useState(defaultBaseUrl);
  const [capabilities, setCapabilities] = useState<Capability[]>(ALL_CAPABILITIES);
  const [joinAfter, setJoinAfter] = useState(true);
  const [existingMemberId, setExistingMemberId] = useState("");
  const [errorState, setErrorState] = useState<MutationError | null>(null);

  const previousContext = useRef({ mode, networkId, defaultBaseUrl });

  useEffect(() => {
    const previousDefaultBaseUrl = previousContext.current.defaultBaseUrl;
    setBaseUrl((currentBaseUrl) =>
      currentBaseUrl === previousDefaultBaseUrl ? defaultBaseUrl : currentBaseUrl,
    );
    setErrorState(null);
    previousContext.current = { mode, networkId, defaultBaseUrl };
  }, [mode, networkId, defaultBaseUrl]);

  const handleMutationError = (err: unknown, fallback: string, inScope = true, context = "") => {
    const isAuthGuard = isOperatorGuardError(err);
    const msg = context + formatMutationError(err, fallback, Boolean(getStoredOperatorToken()));
    if (inScope) {
      setErrorState(mutationError(msg, isAuthGuard));
    }
    showToast(msg, isAuthGuard ? "warning" : "error", { announced: !inScope });
  };

  const directoryQuery = useQuery({
    queryKey: ["directory", mode, apiBaseUrl, networkId],
    queryFn: () => api.getNetworkDirectory(networkId),
  });

  const networksQuery = useQuery({
    queryKey: ["networks", mode, apiBaseUrl],
    queryFn: () => api.listNetworks(),
  });

  const institutionsQuery = useQuery({
    queryKey: ["institutions", mode, apiBaseUrl],
    queryFn: () => api.listInstitutions(),
  });

  const toggleCapability = (cap: Capability) => {
    setCapabilities((prev) =>
      prev.includes(cap) ? prev.filter((c) => c !== cap) : [...prev, cap],
    );
  };

  const refreshMembers = () => {
    queryClient.invalidateQueries({ queryKey: ["directory", mode, apiBaseUrl, networkId] });
    queryClient.invalidateQueries({ queryKey: ["networks", mode, apiBaseUrl] });
  };

  const viewScope = JSON.stringify([mode, apiBaseUrl, networkId]);
  const viewScopeRef = useRef(viewScope);
  useLayoutEffect(() => {
    viewScopeRef.current = viewScope;
  }, [viewScope]);
  // The callbacks of a mutation see the network shown when it ends; these are of the one where it began.
  const captureScope = () => ({
    isSameScope: () => viewScopeRef.current === viewScope,
    refreshMembers,
    refreshInstitutions: () =>
      queryClient.invalidateQueries({ queryKey: ["institutions", mode, apiBaseUrl] }),
  });

  const join = async (institutionId: string) => {
    try {
      await api.addNetworkMember(networkId, institutionId);
    } catch (err) {
      if (isOperatorGuardError(err)) {
        throw err;
      }
      // Maybe only the reply was lost. Ask the registry: the cached networks are older than the join.
      const current = await api.listNetworks().catch(() => {
        throw new Error(
          `${formatMutationError(err, "Failed to add member")} (the members of ${networkId} can't be read either, so ${institutionId} may have joined)`,
        );
      });
      if (!current.find((n) => n.id === networkId)?.memberIds.includes(institutionId)) {
        throw err;
      }
    }
  };

  const registerMutation = useMutation({
    networkMode: mutationNetworkMode(mode),
    onMutate: captureScope,
    mutationFn: async () => {
      const created = await api.registerInstitution({
        id,
        name,
        type,
        baseUrl,
        capabilities,
      });
      if (joinAfter) {
        try {
          await join(created.id);
        } catch (err) {
          const context = `${created.id} is registered. Joining ${networkId} failed: `;
          return { created, joinFailure: { err, context } };
        }
      }
      return { created };
    },
    onSuccess: ({ created, joinFailure }, _vars, scope) => {
      const inScope = scope.isSameScope();
      if (joinFailure) {
        if (inScope) {
          // The picker offers the join alone, so nobody has to register again.
          setExistingMemberId(created.id);
        }
        handleMutationError(joinFailure.err, "Failed to add member", inScope, joinFailure.context);
      } else if (inScope) {
        setErrorState(null);
      }
    },
    onSettled: (_data, _err, _vars, scope) => {
      scope?.refreshMembers();
      scope?.refreshInstitutions();
    },
    onError: (err, _vars, scope) =>
      handleMutationError(err, "Registration failed", scope?.isSameScope()),
  });

  const addMemberMutation = useMutation({
    networkMode: mutationNetworkMode(mode),
    onMutate: captureScope,
    mutationFn: join,
    onSuccess: (_data, _vars, scope) => {
      if (!scope.isSameScope()) return;
      setErrorState(null);
      setExistingMemberId("");
    },
    onSettled: (_data, _err, _vars, scope) => scope?.refreshMembers(),
    onError: (err, _vars, scope) =>
      handleMutationError(err, "Failed to add member", scope?.isSameScope()),
  });

  const directory = directoryQuery.data;
  const networks = networksQuery.data ?? [];
  // The directory has the active participants only; a suspended one is still a member.
  const memberIds = new Set([
    ...(networks.find((n) => n.id === networkId)?.memberIds ?? []),
    ...(directory?.participants ?? []).map((p) => p.id),
  ]);
  // Demo runs without a connection, where its reads are paused but its joins are not.
  const membersRead =
    networksQuery.isSuccess &&
    !networksQuery.isFetching &&
    !(mode === "live" && networksQuery.isPaused);
  const availableToJoin = (institutionsQuery.data ?? []).filter((inst) => !memberIds.has(inst.id));
  const selectedExistingId =
    existingMemberId && availableToJoin.some((i) => i.id === existingMemberId)
      ? existingMemberId
      : (availableToJoin[0]?.id ?? "");

  return (
    <div className="grid gap-4 lg:grid-cols-3">
      {errorState && (
        <div className="lg:col-span-3">
          <MutationAlert
            key={errorState.id}
            message={errorState.message}
            isAuthGuard={errorState.isAuthGuard}
            mode={mode}
            onOpenLiveAuth={onOpenLiveAuth}
          />
        </div>
      )}
      <div className="space-y-4 lg:col-span-2">
        {/* Networks Summary */}
        <div className="rounded-xl border border-slate-200 bg-white p-4 dark:border-slate-800 dark:bg-slate-900">
          <div className="mb-3 flex items-center gap-2">
            <Globe className="h-4 w-4 text-signal-600 dark:text-signal-400" />
            <h2 className="text-sm font-semibold">Registered Networks</h2>
          </div>
          <div className="grid gap-3 sm:grid-cols-2">
            {networks.map((n) => {
              const isActive = n.id === networkId;
              return (
                <button
                  key={n.id}
                  type="button"
                  onClick={() => onSelectNetwork?.(n.id)}
                  className={cn(
                    "rounded-lg border p-3 text-left transition",
                    isActive
                      ? "border-signal-500/60 bg-signal-500/5 ring-1 ring-signal-500/30"
                      : "border-slate-200 hover:border-slate-300 dark:border-slate-800 dark:hover:border-slate-700",
                  )}
                >
                  <div className="flex items-center justify-between gap-2">
                    <span className="flex items-center gap-1.5 font-mono text-xs font-semibold">
                      {n.id}
                      {isActive && (
                        <span className="rounded bg-signal-500/15 px-1.5 py-0.5 text-[10px] font-semibold text-signal-700 dark:text-signal-300">
                          ACTIVE
                        </span>
                      )}
                    </span>
                    <SyntheticBadge />
                  </div>
                  <p className="mt-1 text-xs text-slate-600 dark:text-slate-400">
                    {n.name}
                  </p>
                  <div className="mt-2 flex flex-wrap gap-2 font-mono text-[11px] text-slate-600 dark:text-slate-400">
                    <span>scheme: {n.scheme.id}</span>
                    <span>currencies: {n.currencies.join(", ")}</span>
                    <span>members: {n.memberIds.length}</span>
                  </div>
                </button>
              );
            })}
          </div>
        </div>

        {/* Active Directory */}
        <div className="rounded-xl border border-slate-200 bg-white p-4 dark:border-slate-800 dark:bg-slate-900">
          <div className="mb-3 flex flex-wrap items-center justify-between gap-2">
            <div className="flex items-center gap-2">
              <Building2 className="h-4 w-4 text-emerald-500" />
              <h2 className="text-sm font-semibold">
                Network Directory — <span className="font-mono">{networkId}</span>
              </h2>
            </div>
            <span className="font-mono text-xs text-slate-600 dark:text-slate-400">
              GET /api/v1/networks/{networkId}/directory
            </span>
          </div>

          {availableToJoin.length > 0 && (
            <div className="mb-3 flex flex-wrap items-center gap-2 rounded-lg border border-slate-200 bg-slate-50 p-2.5 text-xs dark:border-slate-800 dark:bg-slate-950/60">
              <label htmlFor="existing-member-id" className="text-slate-600 dark:text-slate-400">
                Add registered participant:
              </label>
              <select
                id="existing-member-id"
                name="existingInstitutionId"
                value={selectedExistingId}
                onChange={(e) => setExistingMemberId(e.target.value)}
                className="rounded-md border border-slate-200 bg-white px-2 py-1 font-mono text-xs dark:border-slate-700 dark:bg-slate-900"
              >
                {availableToJoin.map((inst) => (
                  <option key={inst.id} value={inst.id}>
                    {inst.id} ({inst.name})
                  </option>
                ))}
              </select>
              {networksQuery.isError ? (
                <>
                  <button
                    type="button"
                    disabled={networksQuery.isFetching}
                    onClick={refreshMembers}
                    className="rounded-md border border-slate-300 px-2.5 py-1 text-xs font-semibold hover:bg-slate-100 disabled:opacity-50 dark:border-slate-700 dark:hover:bg-slate-800"
                  >
                    Read members again
                  </button>
                  <span className="text-slate-600 dark:text-slate-400">
                    The members of {networkId} can&apos;t be read.
                  </span>
                </>
              ) : (
                <button
                  type="button"
                  disabled={!selectedExistingId || !membersRead || addMemberMutation.isPending}
                  onClick={() => selectedExistingId && addMemberMutation.mutate(selectedExistingId)}
                  className="inline-flex items-center gap-1 rounded-md bg-emerald-700 px-2.5 py-1 text-xs font-semibold text-white hover:bg-emerald-800 disabled:opacity-50"
                >
                  <UserPlus className="h-3.5 w-3.5" />
                  Join {networkId}
                </button>
              )}
            </div>
          )}

          <div className="divide-y divide-slate-100 dark:divide-slate-800">
            {(directory?.participants ?? []).map((p) => (
              <div
                key={p.id}
                className="flex flex-wrap items-center justify-between gap-2 py-3 text-xs"
              >
                <div className="space-y-0.5">
                  <div className="flex items-center gap-2">
                    <span className="font-mono font-semibold">{p.id}</span>
                    <span className="text-slate-600 dark:text-slate-400">{p.name}</span>
                    <span className="rounded bg-emerald-500/15 px-1.5 py-0.5 font-mono text-[10px] font-semibold text-emerald-800 dark:text-emerald-300">
                      {p.status}
                    </span>
                  </div>
                  <div className="font-mono text-[11px] text-slate-600 dark:text-slate-400">
                    {p.baseUrl} · {p.type}
                  </div>
                </div>
                <div className="flex flex-wrap gap-1">
                  {p.capabilities.map((cap) => (
                    <span
                      key={cap}
                      className="rounded border border-slate-200 bg-slate-50 px-1.5 py-0.5 font-mono text-[10px] text-slate-600 dark:border-slate-700 dark:bg-slate-950 dark:text-slate-300"
                    >
                      {cap}
                      {!ALL_CAPABILITIES.includes(cap) && " · API only"}
                    </span>
                  ))}
                </div>
              </div>
            ))}
          </div>
        </div>
      </div>

      {/* Register Institution */}
      <div className="h-fit space-y-3 rounded-xl border border-slate-200 bg-white p-4 dark:border-slate-800 dark:bg-slate-900">
        <h2 className="text-sm font-semibold">Register Participant</h2>
        <p className="text-xs text-slate-600 dark:text-slate-400">
          Connect any service implementing the 4-endpoint{" "}
          <span className="font-mono">finsim/v1</span> contract.
        </p>

        <label htmlFor="inst-id" className="block space-y-1 text-xs">
          <span className="text-slate-600 dark:text-slate-400">Institution ID</span>
          <input
            id="inst-id"
            name="institutionId"
            value={id}
            onChange={(e) => setId(e.target.value)}
            className="w-full rounded-lg border border-slate-200 bg-slate-50 px-2.5 py-1.5 font-mono text-xs dark:border-slate-700 dark:bg-slate-950"
          />
        </label>

        <label htmlFor="inst-name" className="block space-y-1 text-xs">
          <span className="text-slate-600 dark:text-slate-400">Display Name</span>
          <input
            id="inst-name"
            name="institutionName"
            value={name}
            onChange={(e) => setName(e.target.value)}
            className="w-full rounded-lg border border-slate-200 bg-slate-50 px-2.5 py-1.5 text-xs dark:border-slate-700 dark:bg-slate-950"
          />
        </label>

        <label htmlFor="inst-type" className="block space-y-1 text-xs">
          <span className="text-slate-600 dark:text-slate-400">Type</span>
          <select
            id="inst-type"
            name="institutionType"
            value={type}
            onChange={(e) => setType(e.target.value as InstitutionType)}
            className="w-full rounded-lg border border-slate-200 bg-slate-50 px-2.5 py-1.5 font-mono text-xs dark:border-slate-700 dark:bg-slate-950"
          >
            <option value="BANK">BANK</option>
            <option value="PAYMENT_GATEWAY">PAYMENT_GATEWAY</option>
            <option value="MERCHANT">MERCHANT</option>
            <option value="CUSTOM">CUSTOM</option>
          </select>
        </label>

        <label htmlFor="inst-base-url" className="block space-y-1 text-xs">
          <span className="text-slate-600 dark:text-slate-400">Base URL</span>
          <input
            id="inst-base-url"
            name="baseUrl"
            value={baseUrl}
            onChange={(e) => setBaseUrl(e.target.value)}
            className="w-full rounded-lg border border-slate-200 bg-slate-50 px-2.5 py-1.5 font-mono text-xs dark:border-slate-700 dark:bg-slate-950"
          />
          {mode === "live" && (
            <span className="block text-[11px] leading-snug text-slate-600 dark:text-slate-400">
              Use a public <span className="font-mono">https://</span> URL or allowed Docker
              service hostname (loopback/private IPs are blocked by prod SSRF policy).
            </span>
          )}
        </label>

        <fieldset className="space-y-1.5 text-xs">
          <legend className="text-slate-600 dark:text-slate-400">Capabilities</legend>
          <div className="space-y-1 rounded-lg border border-slate-200 bg-slate-50 p-2 dark:border-slate-800 dark:bg-slate-950">
            {ALL_CAPABILITIES.map((cap) => (
              <label
                key={cap}
                htmlFor={`cap-${cap}`}
                className="flex items-center gap-2 font-mono text-[11px] text-slate-700 dark:text-slate-300"
              >
                <input
                  id={`cap-${cap}`}
                  name={`capability_${cap}`}
                  type="checkbox"
                  checked={capabilities.includes(cap)}
                  onChange={() => toggleCapability(cap)}
                />
                {cap}
              </label>
            ))}
          </div>
        </fieldset>

        <label htmlFor="inst-auto-join" className="flex items-center gap-2 text-xs text-slate-600 dark:text-slate-300">
          <input
            id="inst-auto-join"
            name="joinAfter"
            type="checkbox"
            checked={joinAfter}
            onChange={(e) => setJoinAfter(e.target.checked)}
          />
          Auto-join <span className="font-mono">{networkId}</span> network
        </label>

        <button
          type="button"
          disabled={registerMutation.isPending || capabilities.length === 0}
          onClick={() => registerMutation.mutate()}
          className="inline-flex w-full items-center justify-center gap-1.5 rounded-lg bg-signal-600 px-3 py-2 text-xs font-semibold text-white hover:bg-signal-700 dark:bg-signal-500 dark:text-slate-950 dark:hover:bg-signal-400 disabled:opacity-50"
        >
          <Plus className="h-3.5 w-3.5" />
          Register Institution
        </button>
      </div>
    </div>
  );
}
