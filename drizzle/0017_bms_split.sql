-- BMS split («Distribuzione BMS»), done on the BMS warehouse scanner.
-- The purchasing program owns the split: it decides how many pieces of each arrived product go to each store and
-- sends the task to the scanner only after the office checked it. It publishes the open splits as one snapshot
-- (by its own id ext_id), later says for which stores the DDT was made, and closes the split.
-- The warehouse owns the events: what was put in each store's place (placed), quantities it changed (qty: they count
-- at once, the office does not confirm them again), which store is complete (ready), and questions to the office (note).
CREATE TABLE bms_split (
  id serial PRIMARY KEY,
  ext_id text NOT NULL UNIQUE,
  supplier text NOT NULL DEFAULT '',
  order_date date,
  arrived_on date,
  note text,
  stores jsonb NOT NULL DEFAULT '[]'::jsonb,
  lines jsonb NOT NULL DEFAULT '[]'::jsonb,
  placed jsonb NOT NULL DEFAULT '{}'::jsonb,
  ready jsonb NOT NULL DEFAULT '{}'::jsonb,
  ddt jsonb NOT NULL DEFAULT '{}'::jsonb,
  state text NOT NULL DEFAULT 'open' CHECK (state IN ('open', 'closed', 'cancelled')),
  sent_by text,
  published_at timestamptz NOT NULL DEFAULT now(),
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now()
);
--> statement-breakpoint
CREATE INDEX bms_split_state ON bms_split (state);
--> statement-breakpoint
CREATE TABLE bms_split_event (
  id serial PRIMARY KEY,
  split_id integer NOT NULL REFERENCES bms_split(id),
  kind text NOT NULL CHECK (kind IN ('placed', 'unplaced', 'qty', 'ready', 'unready', 'note')),
  line_key text,
  stores jsonb NOT NULL DEFAULT '[]'::jsonb,
  alloc jsonb,
  bms integer,
  counted integer,
  text text,
  by_name text NOT NULL,
  device text,
  idem_key text NOT NULL UNIQUE,
  created_at timestamptz NOT NULL DEFAULT now()
);
--> statement-breakpoint
CREATE INDEX bms_split_event_split ON bms_split_event (split_id);
