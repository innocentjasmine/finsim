package main

import (
	"fmt"
	"net/http"
	"os"
	"testing"
)

// Only the test binary serves this loopback fixture, never the participant binary.
func TestReconciliationServer(t *testing.T) {
	port := os.Getenv("FINSIM_RECONCILIATION_PORT")
	if port == "" {
		t.Skip("started by scripts/reconcile-sample-banks.sh")
	}
	bank := NewBank()
	mux := http.NewServeMux()
	mux.Handle("/", NewHandler(bank))
	mux.HandleFunc("GET /sample/accounts", func(w http.ResponseWriter, _ *http.Request) {
		amounts := make(map[string]string)
		for _, ref := range []string{"ACC-1", "ACC-2"} {
			units, ok := bank.Balance(ref)
			if ok {
				amounts[ref] = fmt.Sprintf("%d.%08d", units/unitsPerWhole, units%unitsPerWhole)
			}
		}
		writeJSON(w, http.StatusOK, amounts)
	})
	t.Fatal(http.ListenAndServe("127.0.0.1:"+port, mux))
}
