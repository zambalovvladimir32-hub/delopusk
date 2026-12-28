import base64

ADMIN = {"X-Admin-Token": "test-admin-token-change-me"}

def test_health_and_empty_locations(client):
    assert client.get("/healthz").json()["status"] == "ok"
    assert client.get("/v1/locations").json() == {"locations": []}

def test_admin_routes_require_authentication(client):
    response = client.post("/v1/admin/subscriptions", json={"label": "test", "plan": "starter"})
    assert response.status_code == 401

def test_create_node_and_subscription_returns_base64_feed(client):
    node = client.post("/v1/admin/nodes", headers=ADMIN, json={
        "name": "Germany 01", "country_code": "de", "city": "Frankfurt",
        "protocol": "vless",
        "uri": "vless://example-uuid@example.com:443?security=reality&type=tcp#DE-01",
        "priority": 100})
    assert node.status_code == 201
    assert node.json()["country_code"] == "DE"
    assert "uri" not in node.json()
    created = client.post("/v1/admin/subscriptions", headers=ADMIN,
                          json={"label": "test user", "plan": "starter"})
    assert created.status_code == 201
    payload = created.json()
    assert payload["token"]
    response = client.get(payload["subscription_url_path"])
    assert response.status_code == 200
    raw = base64.b64decode(response.text).decode("utf-8")
    assert raw.startswith("vless://")
    assert "Germany 01" not in raw

def test_revoked_subscription_is_not_delivered(client):
    created = client.post("/v1/admin/subscriptions", headers=ADMIN,
                          json={"label": "revoke me", "plan": "starter"})
    payload = created.json()
    revoke = client.post(f"/v1/admin/subscriptions/{payload['id']}/revoke", headers=ADMIN)
    assert revoke.status_code == 200
    assert client.get(payload["subscription_url_path"]).status_code == 404
