from decimal import Decimal

import pytest
from fastapi.testclient import TestClient

from app import app, bank


client = TestClient(app)


def setup_function() -> None:
    bank.__init__()


@pytest.mark.parametrize("method,path", [("GET", "/invalid-endpoint"), ("POST", "/invalid-endpoint"), ("GET", "/favicon.ico")])
def test_unknown_routes_return_generic_errors(method, path):
    response = client.request(method, path)
    assert response.status_code == 404
    assert response.json() == {"code": "NOT_FOUND", "message": "Endpoint not found."}


def payload(tx="tx-1", direction="DEBIT", account="ACC-1", amount="100.00", **extra):
    return {
        "transactionId": tx,
        "direction": direction,
        "accountReference": account,
        "money": {"amount": amount, "currency": "USD"},
        "reference": "TEST",
        "provenance": "SYNTHETIC",
        **extra,
    }


def test_health_and_capabilities():
    assert client.get("/finsim/v1/institution/health").json() == {
        "status": "UP",
        "contractVersions": ["finsim/v1"],
    }
    assert "ACCOUNT_DEBIT" in client.get("/finsim/v1/institution/capabilities").json()["capabilities"]


def test_debit_credit_and_status():
    debit = client.post("/finsim/v1/payments", headers={"Idempotency-Key": "debit-001"}, json=payload())
    credit = client.post(
        "/finsim/v1/payments",
        headers={"Idempotency-Key": "credit-001"},
        json=payload("tx-2", "CREDIT", "ACC-2", "25.00"),
    )
    assert debit.status_code == credit.status_code == 201
    assert debit.json()["status"] == credit.json()["status"] == "COMPLETED"
    status = client.get("/finsim/v1/payments/tx-1?leg=DEBIT")
    assert status.status_code == 200
    assert status.json() == debit.json()
    assert "reasonCode" not in debit.json()


def test_rejections_are_remembered_and_balances_are_unchanged():
    for key, account, code in [("unknown-1", "NOPE", "AC01"), ("closed-1", "ACC-CLOSED", "AC04")]:
        response = client.post("/finsim/v1/payments", headers={"Idempotency-Key": key}, json=payload(key, account=account))
        assert response.status_code == 422 and response.json()["code"] == code
    response = client.post(
        "/finsim/v1/payments", headers={"Idempotency-Key": "funds-001"}, json=payload("funds", amount="501.00")
    )
    assert response.status_code == 422 and response.json()["code"] == "AM04"
    status = client.get("/finsim/v1/payments/funds?leg=DEBIT")
    assert status.status_code == 200 and status.json()["reasonCode"] == "AM04"


def test_idempotency_replay_and_conflict_do_not_apply_twice():
    first = client.post("/finsim/v1/payments", headers={"Idempotency-Key": "idem-001"}, json=payload())
    replay = client.post("/finsim/v1/payments", headers={"Idempotency-Key": "idem-001"}, json=payload())
    conflict = client.post("/finsim/v1/payments", headers={"Idempotency-Key": "idem-001"}, json=payload(amount="200.00"))
    assert first.status_code == 201 and replay.status_code == 200
    assert replay.json() == first.json()
    assert conflict.status_code == 409 and conflict.json()["code"] == "IDEMPOTENCY_CONFLICT"
    assert bank._balances["ACC-1"] == Decimal("400.00")


def test_the_largest_amounts_keep_every_decimal_through_duplicates_and_the_way_back():
    steps = [
        ("CREDIT", "10000000000000.00000001", "10000000000100.00000001"),
        ("CREDIT", "0.00000001", "10000000000100.00000002"),
        ("CREDIT", "89999999999899.99999997", "99999999999999.99999999"),
        ("DEBIT", "89999999999899.99999997", "10000000000100.00000002"),
        ("DEBIT", "0.00000001", "10000000000100.00000001"),
        ("DEBIT", "10000000000000.00000001", "100.00000000"),
    ]
    for step, (direction, amount, balance) in enumerate(steps):
        for expected_status in (201, 200):
            response = client.post(
                "/finsim/v1/payments",
                headers={"Idempotency-Key": f"boundary-{step}"},
                json=payload(f"step-{step}", direction, "ACC-2", amount),
            )
            assert response.status_code == expected_status
            assert f"{bank._balances['ACC-2']:.8f}" == balance


def test_more_than_14_whole_digits_are_refused_and_change_nothing():
    amount = client.post(
        "/finsim/v1/payments",
        headers={"Idempotency-Key": "limit-amount"},
        json=payload("limit-amount", "CREDIT", "ACC-2", "100000000000000"),
    )
    assert amount.status_code == 400 and amount.json()["code"] == "INVALID_REQUEST"
    balance = client.post(
        "/finsim/v1/payments",
        headers={"Idempotency-Key": "limit-balance"},
        json=payload("limit-balance", "CREDIT", "ACC-2", "99999999999900"),
    )
    assert balance.status_code == 422 and balance.json()["code"] == "AM02"
    status = client.get("/finsim/v1/payments/limit-balance?leg=CREDIT")
    assert status.json()["reasonCode"] == "AM02"
    assert bank._balances["ACC-2"] == Decimal("100.00")


def test_validation_and_not_found_errors():
    assert client.post("/finsim/v1/payments", json=payload()).status_code == 400
    invalid = client.post(
        "/finsim/v1/payments", headers={"Idempotency-Key": "invalid-1"}, json=payload(provenance="REAL")
    )
    assert invalid.status_code == 400 and invalid.json()["code"] == "INVALID_REQUEST"
    missing = client.get("/finsim/v1/payments/nope?leg=CREDIT")
    assert missing.status_code == 404
    assert missing.json() == {"code": "LEG_NOT_FOUND", "message": "This institution has no record of that leg."}
    invalid_leg = client.get("/finsim/v1/payments/nope?leg=BAD")
    assert invalid_leg.status_code == 400 and invalid_leg.json()["code"] == "INVALID_REQUEST"


def test_unsupported_content_type_returns_contract_415():
    response = client.post(
        "/finsim/v1/payments",
        headers={"Idempotency-Key": "media-001", "Content-Type": "text/plain"},
        content="{}",
    )
    assert response.status_code == 415
    assert response.json()["code"] == "UNSUPPORTED_MEDIA_TYPE"


def test_amount_currency_and_key_validation():
    invalid_amount = client.post(
        "/finsim/v1/payments",
        headers={"Idempotency-Key": "amount-01"},
        json=payload(amount="ten dollars"),
    )
    unsupported_currency = client.post(
        "/finsim/v1/payments",
        headers={"Idempotency-Key": "currency-01"},
        json={**payload(), "money": {"amount": "1.00", "currency": "EUR"}},
    )
    short_key = client.post("/finsim/v1/payments", headers={"Idempotency-Key": "short"}, json=payload())
    unicode_digits = client.post(
        "/finsim/v1/payments", headers={"Idempotency-Key": "unicode-01"}, json=payload(amount="١.٠٠")
    )
    assert invalid_amount.status_code == 400
    assert unicode_digits.status_code == 400
    assert unsupported_currency.status_code == 422
    assert unsupported_currency.json()["code"] == "AM03"
    assert short_key.status_code == 400


@pytest.mark.parametrize("field", ["transactionId", "accountReference", "reference"])
def test_whitespace_only_identifiers_are_rejected(field):
    values = {"transactionId": "tx-space", "accountReference": "ACC-1", "reference": "TEST"}
    values[field] = "   "
    response = client.post(
        "/finsim/v1/payments", headers={"Idempotency-Key": "whitespace-01"}, json=payload(**values)
    )
    assert response.status_code == 400
    assert response.json()["code"] == "INVALID_REQUEST"


def test_reversal_restores_balance_once_and_validates_original_debit():
    debit = client.post(
        "/finsim/v1/payments",
        headers={"Idempotency-Key": "reversal-01"},
        json=payload("debit-to-reverse", amount="5.00"),
    )
    reversal = client.post(
        "/finsim/v1/payments",
        headers={"Idempotency-Key": "reversal-02"},
        json=payload("debit-reversal", "CREDIT", amount="5.00", reversalOf="debit-to-reverse"),
    )
    second = client.post(
        "/finsim/v1/payments",
        headers={"Idempotency-Key": "reversal-03"},
        json=payload("second-reversal", "CREDIT", amount="5.00", reversalOf="debit-to-reverse"),
    )
    unknown = client.post(
        "/finsim/v1/payments",
        headers={"Idempotency-Key": "reversal-04"},
        json=payload("unknown-reversal", "CREDIT", amount="5.00", reversalOf="missing-debit"),
    )
    assert debit.status_code == reversal.status_code == 201
    assert second.status_code == 422 and second.json()["code"] == "DUPL"
    assert unknown.status_code == 422 and unknown.json()["code"] == "MS03"
    assert bank._balances["ACC-1"] == Decimal("500.00")


def test_reversal_amount_must_match_completed_debit():
    client.post(
        "/finsim/v1/payments",
        headers={"Idempotency-Key": "reversal-05"},
        json=payload("debit-mismatch", amount="5.00"),
    )
    response = client.post(
        "/finsim/v1/payments",
        headers={"Idempotency-Key": "reversal-06"},
        json=payload("mismatch-reversal", "CREDIT", amount="4.00", reversalOf="debit-mismatch"),
    )
    assert response.status_code == 422 and response.json()["code"] == "MS03"
