"""Create the initial KJ6 NEXUS control-plane schema.

Revision ID: 0001_initial_schema
Revises:
Create Date: 2026-12-29
"""

from alembic import op
import sqlalchemy as sa

revision = "0001_initial_schema"
down_revision = None
branch_labels = None
depends_on = None


def upgrade() -> None:
    op.create_table(
        "nodes",
        sa.Column("id", sa.String(length=36), nullable=False),
        sa.Column("name", sa.String(length=80), nullable=False),
        sa.Column("country_code", sa.String(length=2), nullable=False),
        sa.Column("city", sa.String(length=80), nullable=False),
        sa.Column("protocol", sa.String(length=20), nullable=False),
        sa.Column("uri_ciphertext", sa.Text(), nullable=False),
        sa.Column("priority", sa.Integer(), nullable=False),
        sa.Column("enabled", sa.Boolean(), nullable=False),
        sa.Column("created_at", sa.DateTime(timezone=True), nullable=False),
        sa.PrimaryKeyConstraint("id"),
    )
    op.create_index("ix_nodes_country_code", "nodes", ["country_code"], unique=False)
    op.create_index("ix_nodes_enabled", "nodes", ["enabled"], unique=False)

    op.create_table(
        "subscriptions",
        sa.Column("id", sa.String(length=36), nullable=False),
        sa.Column("token_hash", sa.String(length=64), nullable=False),
        sa.Column("label", sa.String(length=100), nullable=False),
        sa.Column("plan", sa.String(length=30), nullable=False),
        sa.Column("expires_at", sa.DateTime(timezone=True), nullable=True),
        sa.Column("enabled", sa.Boolean(), nullable=False),
        sa.Column("created_at", sa.DateTime(timezone=True), nullable=False),
        sa.PrimaryKeyConstraint("id"),
    )
    op.create_index("ix_subscriptions_enabled", "subscriptions", ["enabled"], unique=False)
    op.create_index("ix_subscriptions_token_hash", "subscriptions", ["token_hash"], unique=True)


def downgrade() -> None:
    op.drop_index("ix_subscriptions_token_hash", table_name="subscriptions")
    op.drop_index("ix_subscriptions_enabled", table_name="subscriptions")
    op.drop_table("subscriptions")
    op.drop_index("ix_nodes_enabled", table_name="nodes")
    op.drop_index("ix_nodes_country_code", table_name="nodes")
    op.drop_table("nodes")
