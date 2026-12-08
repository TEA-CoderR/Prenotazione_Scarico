-- Transfers between stores («Trasferimenti»), executed on the scanners.
-- The purchasing program owns the transfer: it proposes and approves it (from → to, lines in pieces), later
-- writes the ERP DDT it matched, and closes or cancels it. It publishes the open transfers as one snapshot
-- (by its own id ext_id) and reads the stores' events back by cursor (store_transfer_event.id).
-- The stores own the events: what the sending store picked (and why less), what the receiving store got.
CREATE TABLE store_transfer (
  id serial PRIMARY KEY,
  ext_id text NOT NULL UNIQUE,
  from_code smallint NOT NULL REFERENCES entity(code),
  to_code smallint NOT NULL REFERENCES entity(code),
  due date,
  note text,
  lines jsonb NOT NULL DEFAULT '[]'::jsonb,
  ddt text,
  ddt_on date,
  state text NOT NULL DEFAULT 'open' CHECK (state IN ('open', 'closed', 'cancelled')),
  status text NOT NULL DEFAULT 'approved'
    CHECK (status IN ('approved', 'picked', 'shipped', 'received', 'closed', 'cancelled')),
  picked jsonb,
  colli integer,
  picked_by text,
  picked_at timestamptz,
  received jsonb,
  received_by text,
  received_at timestamptz,
  published_at timestamptz NOT NULL DEFAULT now(),
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CHECK (from_code <> to_code)
);
--> statement-breakpoint
CREATE INDEX store_transfer_from ON store_transfer (from_code, status);
--> statement-breakpoint
CREATE INDEX store_transfer_to ON store_transfer (to_code, status);
--> statement-breakpoint
CREATE TABLE store_transfer_event (
  id serial PRIMARY KEY,
  transfer_id integer NOT NULL REFERENCES store_transfer(id),
  kind text NOT NULL CHECK (kind IN ('picked', 'received')),
  entity_code smallint NOT NULL REFERENCES entity(code),
  lines jsonb NOT NULL DEFAULT '[]'::jsonb,
  colli integer,
  by_name text NOT NULL,
  device text,
  idem_key text NOT NULL UNIQUE,
  created_at timestamptz NOT NULL DEFAULT now()
);
--> statement-breakpoint
CREATE INDEX store_transfer_event_transfer ON store_transfer_event (transfer_id);
