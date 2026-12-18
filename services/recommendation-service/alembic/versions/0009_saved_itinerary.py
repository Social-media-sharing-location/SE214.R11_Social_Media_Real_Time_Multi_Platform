"""Store caller-owned itineraries with a catalog snapshot for each stop."""

import sqlalchemy as sa
from sqlalchemy.dialects.postgresql import JSONB

from alembic import op

revision = "0009"
down_revision = "0008"


def upgrade() -> None:
    op.create_table(
        "saved_itinerary",
        sa.Column("id", sa.Uuid(), primary_key=True),
        sa.Column("owner_id", sa.String(255), nullable=False),
        sa.Column("title", sa.String(120), nullable=False),
        sa.Column("area_name", sa.String(120), nullable=False),
        sa.Column("starts_near_user", sa.Boolean(), nullable=False, server_default=sa.false()),
        sa.Column("stops", JSONB(), nullable=False),
        sa.Column("created_at", sa.DateTime(timezone=True), nullable=False),
        sa.Column("updated_at", sa.DateTime(timezone=True), nullable=False),
    )
    op.create_index("ix_saved_itinerary_owner_created", "saved_itinerary", ["owner_id", "created_at", "id"])


def downgrade() -> None:
    op.drop_table("saved_itinerary")
