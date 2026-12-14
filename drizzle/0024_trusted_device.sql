-- «Ricorda questo dispositivo per 90 giorni» (2026-12-14, user: «every login on the web asks for the code, too annoying»):
-- after the authenticator code was given once on a browser, that browser signs in with the password only for 90 days.
-- Removed when the password or the authenticator is reset, or the account is disabled.
CREATE TABLE trusted_device (
  token_hash text PRIMARY KEY,
  user_id integer NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
  created_at timestamptz NOT NULL DEFAULT now(),
  expires_at timestamptz NOT NULL
);
--> statement-breakpoint
CREATE INDEX trusted_device_user_idx ON trusted_device (user_id);
