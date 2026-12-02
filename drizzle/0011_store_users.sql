-- People of the stores (and the purchasing office) get their own accounts on the platform: the store web app
-- «CASA&TE Negozio» (/negozio). Store accounts are scoped to stores (entity codes), not to warehouses (sites).
--   store_staff   : addetto — works for the stores in user_store
--   store_manager : responsabile — as store_staff, plus the store's team and activity
--   buyer         : ufficio acquisti — every store, read and answer
ALTER TYPE user_role ADD VALUE IF NOT EXISTS 'store_staff';
--> statement-breakpoint
ALTER TYPE user_role ADD VALUE IF NOT EXISTS 'store_manager';
--> statement-breakpoint
ALTER TYPE user_role ADD VALUE IF NOT EXISTS 'buyer';
--> statement-breakpoint
CREATE TABLE user_store (
  user_id integer NOT NULL REFERENCES app_user(id),
  entity_code smallint NOT NULL REFERENCES entity(code),
  PRIMARY KEY (user_id, entity_code)
);
