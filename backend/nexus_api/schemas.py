from __future__ import annotations
from datetime import datetime
from typing import Literal
from pydantic import BaseModel, ConfigDict, Field, field_validator, model_validator

Protocol = Literal["vless", "vmess", "trojan", "shadowsocks", "hysteria2", "tuic"]

class NodeCreate(BaseModel):
    name: str = Field(min_length=1, max_length=80)
    country_code: str = Field(min_length=2, max_length=2)
    city: str = Field(default="", max_length=80)
    protocol: Protocol
    uri: str = Field(min_length=12, max_length=8192)
    priority: int = Field(default=100, ge=0, le=10000)

    @field_validator("country_code")
    @classmethod
    def normalize_country_code(cls, value: str) -> str:
        value = value.strip().upper()
        if len(value) != 2 or not all("A" <= char <= "Z" for char in value):
            raise ValueError("country_code must be a two-letter ISO code")
        return value

    @field_validator("uri")
    @classmethod
    def validate_uri_scheme(cls, value: str) -> str:
        value = value.strip()
        scheme = value.partition("://")[0].lower()
        scheme = {"ss": "shadowsocks", "hy2": "hysteria2"}.get(scheme, scheme)
        if scheme not in {"vless", "vmess", "trojan", "shadowsocks", "hysteria2", "tuic"}:
            raise ValueError("Unsupported share URI scheme")
        if "\\n" in value or "\\r" in value:
            raise ValueError("One node URI per request; newlines are not allowed")
        return value

    @model_validator(mode="after")
    def protocol_must_match_uri(self):
        scheme = self.uri.partition("://")[0].lower()
        scheme = {"ss": "shadowsocks", "hy2": "hysteria2"}.get(scheme, scheme)
        if scheme != self.protocol:
            raise ValueError("protocol must match the share URI scheme")
        return self

class NodeStatusUpdate(BaseModel):
    enabled: bool

class NodeOut(BaseModel):
    model_config = ConfigDict(from_attributes=True)
    id: str
    name: str
    country_code: str
    city: str
    protocol: str
    priority: int
    enabled: bool
    created_at: datetime

class SubscriptionCreate(BaseModel):
    label: str = Field(default="", max_length=100)
    plan: str = Field(default="starter", min_length=1, max_length=30)
    expires_at: datetime | None = None

class SubscriptionOut(BaseModel):
    model_config = ConfigDict(from_attributes=True)
    id: str
    label: str
    plan: str
    expires_at: datetime | None
    enabled: bool
    created_at: datetime

class SubscriptionCreated(SubscriptionOut):
    token: str
    subscription_url_path: str
