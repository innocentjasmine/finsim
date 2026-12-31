import example from "./payment-example.json";

const { fault, debit, credit } = example;
export const faultCommand =
  `finsim fault add --target ${fault.target} --type ${fault.type} --stage ${fault.stage} ` +
  `--behavior ${fault.behavior} --times ${fault.times}`;

export const transferCommand =
  `finsim transfer --network sandbox --from bank-a:${debit.accountReference} ` +
  `--to ${fault.target}:${credit.accountReference} --amount ${credit.money.amount} ` +
  `--currency ${credit.money.currency} --reference ${credit.reference} ` +
  `--idempotency-key ${credit.reference}-0001 --json`;

export const scenarioCommand =
  "finsim scenario run docs/scenarios/lost-credit-timeout-and-recovery.yaml --verify-replay";

export const resolveCommands = 'finsim trace "$tx"\nfinsim resolve "$tx"\nfinsim trace "$tx"';

export const balanceCommands =
  "curl http://localhost:9001/sample/accounts\ncurl http://localhost:9002/sample/accounts";
