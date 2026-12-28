import os
from cryptography.fernet import Fernet

os.environ.setdefault("APP_ENV", "test")
os.environ.setdefault("DATABASE_URL", "sqlite://")
os.environ.setdefault("NEXUS_ADMIN_TOKEN", "test-admin-token-change-me")
os.environ.setdefault("NEXUS_DATA_KEY", Fernet.generate_key().decode())

import pytest
from fastapi.testclient import TestClient
from nexus_api.db import Base, engine
from nexus_api.main import app

@pytest.fixture()
def client():
    Base.metadata.drop_all(bind=engine)
    Base.metadata.create_all(bind=engine)
    with TestClient(app) as test_client:
        yield test_client
