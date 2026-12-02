-- Phase 1 of the store web app: deliveries to the stores («Arrivi»).
-- The purchasing program owns the orders: it publishes the open orders of each store (snapshot, by its own
-- order id ext_id) and reads the stores' receipts back by cursor (store_receipt.id) into its order tracking.
-- The stores own the receipts: what arrived, what was missing, what they refused and why.
CREATE TABLE store_order (
  id serial PRIMARY KEY,
  ext_id text NOT NULL UNIQUE,
  entity_code smallint NOT NULL REFERENCES entity(code),
  supplier text NOT NULL,
  ordered_on date NOT NULL,
  expected date,
  status text NOT NULL DEFAULT 'ordered'
    CHECK (status IN ('ordered', 'confirmed', 'shipped', 'partial', 'stuck', 'arrived', 'closed')),
  is_open boolean NOT NULL DEFAULT true,
  amount numeric(12, 2),
  boxes numeric(10, 2) NOT NULL DEFAULT 0,
  lines jsonb NOT NULL DEFAULT '[]'::jsonb,
  note text,
  published_at timestamptz NOT NULL DEFAULT now(),
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now()
);
--> statement-breakpoint
CREATE INDEX store_order_entity_open ON store_order (entity_code, is_open);
--> statement-breakpoint
CREATE TABLE store_receipt (
  id serial PRIMARY KEY,
  order_id integer NOT NULL REFERENCES store_order(id),
  entity_code smallint NOT NULL REFERENCES entity(code),
  result text NOT NULL CHECK (result IN ('full', 'partial', 'refused')),
  ddt text,
  reason text,
  note text,
  lines jsonb NOT NULL DEFAULT '[]'::jsonb,
  by_user_id integer REFERENCES app_user(id),
  by_name text NOT NULL,
  idem_key text NOT NULL UNIQUE,
  created_at timestamptz NOT NULL DEFAULT now()
);
--> statement-breakpoint
CREATE INDEX store_receipt_order ON store_receipt (order_id);
