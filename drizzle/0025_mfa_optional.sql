-- Two-step verification can be switched off per account (2026-12-15, user: «有时候我不想用两步验证，可以让门店自己去选择开启»).
-- Default on: nothing changes for existing accounts until a store manager / the administrator switches it off.
ALTER TABLE app_user ADD COLUMN mfa_required boolean NOT NULL DEFAULT true;
