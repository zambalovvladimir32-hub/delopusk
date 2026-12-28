from alembic import command
from alembic.config import Config
from sqlalchemy import create_engine, inspect, text


def test_initial_schema_migration_is_repeatable(tmp_path, monkeypatch):
    database_path = tmp_path / "migration-check.db"
    database_url = f"sqlite:///{database_path.as_posix()}"
    monkeypatch.setenv("ALEMBIC_DATABASE_URL", database_url)

    config = Config("alembic.ini")
    command.upgrade(config, "head")
    command.upgrade(config, "head")

    engine = create_engine(database_url)
    try:
        inspector = inspect(engine)
        assert set(inspector.get_table_names()) == {
            "alembic_version",
            "nodes",
            "subscriptions",
        }
        assert {index["name"] for index in inspector.get_indexes("nodes")} == {
            "ix_nodes_country_code",
            "ix_nodes_enabled",
        }
        assert {index["name"] for index in inspector.get_indexes("subscriptions")} == {
            "ix_subscriptions_enabled",
            "ix_subscriptions_token_hash",
        }
        with engine.connect() as connection:
            revision = connection.execute(
                text("SELECT version_num FROM alembic_version")
            ).scalar_one()
        assert revision == "0001_initial_schema"
    finally:
        engine.dispose()
