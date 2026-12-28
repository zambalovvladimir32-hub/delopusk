from __future__ import annotations
import base64
import os
import uuid
from datetime import datetime, timezone
from typing import Annotated
from fastapi import Depends, FastAPI, Header, HTTPException, status
from fastapi.responses import PlainTextResponse
from sqlalchemy import func, select, text
from sqlalchemy.orm import Session
from .db import Base, engine, get_db
from .models import Node, Subscription
from .schemas import NodeCreate, NodeOut, NodeStatusUpdate, SubscriptionCreate, SubscriptionCreated, SubscriptionOut
from .security import decrypt_node_uri, encrypt_node_uri, hash_subscription_token, new_subscription_token, verify_admin_token

APP_ENV = os.getenv("APP_ENV", "development").lower()
Base.metadata.create_all(bind=engine)
app = FastAPI(title="KJ6 NEXUS Control Plane", version="0.1.0",
              docs_url="/docs" if APP_ENV != "production" else None, redoc_url=None)

def require_admin(x_admin_token: Annotated[str | None, Header(alias="X-Admin-Token")] = None) -> None:
    if not os.getenv("NEXUS_ADMIN_TOKEN"):
        raise HTTPException(status_code=503, detail="Admin API is not configured")
    if not verify_admin_token(x_admin_token):
        raise HTTPException(status_code=401, detail="Invalid admin token")

DB = Annotated[Session, Depends(get_db)]

def _is_expired(expires_at: datetime | None) -> bool:
    if expires_at is None:
        return False
    if expires_at.tzinfo is None:
        expires_at = expires_at.replace(tzinfo=timezone.utc)
    return expires_at <= datetime.now(timezone.utc)

@app.get("/healthz")
def healthz(db: DB):
    db.execute(text("SELECT 1"))
    return {"status": "ok", "service": "kj6-nexus-control-plane"}

@app.get("/v1/locations")
def locations(db: DB):
    rows = db.execute(select(Node.country_code, Node.city, func.count(Node.id))
        .where(Node.enabled.is_(True))
        .group_by(Node.country_code, Node.city)
        .order_by(Node.country_code, Node.city)).all()
    return {"locations": [{"country_code": country, "city": city, "available_nodes": count}
                          for country, city, count in rows]}

@app.get("/v1/subscribe/{token}", response_class=PlainTextResponse)
def get_subscription(token: str, db: DB):
    if len(token) < 40 or len(token) > 64:
        raise HTTPException(status_code=404, detail="Subscription not found")
    subscription = db.scalar(select(Subscription).where(
        Subscription.token_hash == hash_subscription_token(token)))
    if subscription is None or not subscription.enabled or _is_expired(subscription.expires_at):
        raise HTTPException(status_code=404, detail="Subscription not found or expired")
    nodes = db.scalars(select(Node).where(Node.enabled.is_(True))
        .order_by(Node.priority.desc(), Node.country_code, Node.name)).all()
    if not nodes:
        raise HTTPException(status_code=503, detail="No VPN nodes are currently available")
    try:
        plain_text = "\n".join(decrypt_node_uri(node.uri_ciphertext) for node in nodes) + "\n"
    except RuntimeError as exc:
        raise HTTPException(status_code=503, detail="Subscription service configuration error") from exc
    encoded = base64.b64encode(plain_text.encode("utf-8")).decode("ascii")
    return PlainTextResponse(encoded, headers={
        "Cache-Control": "no-store, private", "Pragma": "no-cache",
        "X-Content-Type-Options": "nosniff", "profile-title": "KJ6 NEXUS"})

@app.get("/v1/admin/nodes", response_model=list[NodeOut], dependencies=[Depends(require_admin)])
def list_nodes(db: DB):
    return db.scalars(select(Node).order_by(Node.country_code, Node.name)).all()

@app.post("/v1/admin/nodes", response_model=NodeOut, status_code=status.HTTP_201_CREATED,
          dependencies=[Depends(require_admin)])
def create_node(payload: NodeCreate, db: DB):
    node = Node(id=str(uuid.uuid4()), name=payload.name.strip(), country_code=payload.country_code,
        city=payload.city.strip(), protocol=payload.protocol, uri_ciphertext=encrypt_node_uri(payload.uri),
        priority=payload.priority, enabled=True, created_at=datetime.now(timezone.utc))
    db.add(node)
    db.commit()
    db.refresh(node)
    return node

@app.patch("/v1/admin/nodes/{node_id}", response_model=NodeOut, dependencies=[Depends(require_admin)])
def update_node_status(node_id: str, payload: NodeStatusUpdate, db: DB):
    node = db.get(Node, node_id)
    if node is None:
        raise HTTPException(status_code=404, detail="Node not found")
    node.enabled = payload.enabled
    db.commit()
    db.refresh(node)
    return node

@app.get("/v1/admin/subscriptions", response_model=list[SubscriptionOut],
         dependencies=[Depends(require_admin)])
def list_subscriptions(db: DB):
    return db.scalars(select(Subscription).order_by(Subscription.created_at.desc())).all()

@app.post("/v1/admin/subscriptions", response_model=SubscriptionCreated,
          status_code=status.HTTP_201_CREATED, dependencies=[Depends(require_admin)])
def create_subscription(payload: SubscriptionCreate, db: DB):
    token = new_subscription_token()
    subscription = Subscription(id=str(uuid.uuid4()), token_hash=hash_subscription_token(token),
        label=payload.label.strip(), plan=payload.plan.strip(), expires_at=payload.expires_at,
        enabled=True, created_at=datetime.now(timezone.utc))
    db.add(subscription)
    db.commit()
    db.refresh(subscription)
    return SubscriptionCreated(id=subscription.id, label=subscription.label, plan=subscription.plan,
        expires_at=subscription.expires_at, enabled=subscription.enabled,
        created_at=subscription.created_at, token=token,
        subscription_url_path=f"/v1/subscribe/{token}")

@app.post("/v1/admin/subscriptions/{subscription_id}/revoke",
          response_model=SubscriptionOut, dependencies=[Depends(require_admin)])
def revoke_subscription(subscription_id: str, db: DB):
    subscription = db.get(Subscription, subscription_id)
    if subscription is None:
        raise HTTPException(status_code=404, detail="Subscription not found")
    subscription.enabled = False
    db.commit()
    db.refresh(subscription)
    return subscription
