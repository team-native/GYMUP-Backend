"""Persist timed exercise sets without changing legacy requests."""
from alembic import op
import sqlalchemy as sa
revision = "0004_set_duration"
down_revision = "0003_auth"
branch_labels = None
depends_on = None

def upgrade():
    op.add_column("workout_sets", sa.Column("duration_seconds", sa.Integer(), nullable=True))
    op.create_check_constraint("ck_set_duration_positive", "workout_sets", "duration_seconds IS NULL OR duration_seconds BETWEEN 1 AND 86400")

def downgrade():
    op.drop_constraint("ck_set_duration_positive", "workout_sets", type_="check")
    op.drop_column("workout_sets", "duration_seconds")
