"""Add password accounts and revocable rotating sessions."""
from alembic import op
revision = "0003_auth"
down_revision = "0002_domain_tables"
branch_labels = None
depends_on = None

def upgrade():
    op.execute("""CREATE TABLE auth_accounts (
        id varchar(128) PRIMARY KEY, email varchar(254) NOT NULL UNIQUE,
        password_hash text NOT NULL, created_at timestamptz NOT NULL DEFAULT now())""")
    op.execute("""CREATE TABLE auth_sessions (
        id varchar(128) PRIMARY KEY, user_id varchar(128) NOT NULL REFERENCES auth_accounts(id),
        expires_at timestamptz NOT NULL, revoked boolean NOT NULL DEFAULT false)""")
    op.execute("""CREATE TABLE auth_refresh_tokens (
        token_hash varchar(64) PRIMARY KEY, session_id varchar(128) NOT NULL REFERENCES auth_sessions(id),
        used boolean NOT NULL DEFAULT false)""")
    op.execute("""CREATE TABLE auth_rate_limits (
        bucket varchar(128) PRIMARY KEY, started_at timestamptz NOT NULL DEFAULT now(), attempts integer NOT NULL DEFAULT 1)""")

def downgrade():
    for table in ["auth_rate_limits", "auth_refresh_tokens", "auth_sessions", "auth_accounts"]:
        op.drop_table(table)
