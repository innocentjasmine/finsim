#!/usr/bin/env bash
# Run a fresh pair of each sample against the platform's PostgreSQL test fixture.
set -euo pipefail
cd "$(dirname "$0")/.."

npm --prefix samples/bank-node run build
(cd samples/bank-go && go test -c -o build/reconciliation.test .)
./gradlew :sample-bank-java:bootJar
mapfile -t jars < <(find "$PWD/samples/bank-java/build/libs" -name 'sample-bank-java-*.jar' ! -name '*-plain.jar')
if [[ ${#jars[@]} != 1 ]]; then
  echo 'Expected one executable sample JAR. Run ./gradlew :sample-bank-java:clean and retry.' >&2
  exit 1
fi

# External processes and their balances are not Gradle test inputs.
FINSIM_RECONCILIATION_JAR="${jars[0]}" ./gradlew :finsim-api:test --rerun --tests '*SampleBankReconciliationTests'
