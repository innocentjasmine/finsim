/**
 * Checks that a successful answer holds the parts of the document in `types.ts` that the Cockpit
 * reads. Enum values stay unchecked: a value added by a newer finsim-api is not a protocol error.
 */
export type ResponseShape = (value: unknown) => boolean;

const text: ResponseShape = (value) => typeof value === "string";
const count: ResponseShape = (value) => typeof value === "number";
const flag: ResponseShape = (value) => typeof value === "boolean";

export const listOf =
  (item: ResponseShape): ResponseShape =>
  (value) =>
    Array.isArray(value) && value.every(item);

const documentWith =
  (fields: Record<string, ResponseShape>): ResponseShape =>
  (value) =>
    typeof value === "object" &&
    value !== null &&
    Object.entries(fields).every(([name, check]) =>
      check((value as Record<string, unknown>)[name]),
    );

const account = documentWith({ institutionId: text, accountReference: text });

const transferSummaryFields = {
  transactionId: text,
  state: text,
  from: account,
  to: account,
  money: documentWith({ amount: text, currency: text }),
  reference: text,
};

export const transferShape = documentWith({
  ...transferSummaryFields,
  stageHistory: listOf(documentWith({ stage: text, outcome: text, at: text })),
});

export const transferPageShape = documentWith({
  items: listOf(documentWith(transferSummaryFields)),
  total: count,
  limit: count,
  offset: count,
});

export const traceShape = documentWith({
  transactionId: text,
  events: listOf(documentWith({ at: text, kind: text })),
});

export const institutionShape = documentWith({
  id: text,
  name: text,
  type: text,
  baseUrl: text,
  capabilities: listOf(text),
  status: text,
});

export const networkShape = documentWith({
  id: text,
  name: text,
  currencies: listOf(text),
  memberIds: listOf(text),
});

export const directoryShape = documentWith({
  networkId: text,
  name: text,
  currencies: listOf(text),
  participants: listOf(institutionShape),
});

export const faultShape = documentWith({ faultId: text, target: text, type: text });

export const clockShape = documentWith({
  virtualNow: text,
  baseline: text,
  pendingEvents: count,
  controlEnabled: flag,
});

export const clockAdvanceShape = documentWith({
  previousVirtualTime: text,
  virtualNow: text,
  drainedEvents: count,
});
