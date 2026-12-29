-- «Altri fornitori» (2026-12-29): the stores order from the other suppliers on the scanner. supplier_plan = what the
-- purchasing program suggests to a store (one row per store, replaced at every publish); supplier_list = the store's list
-- for one supplier, shared by all its scanners: one that is not ordered yet per supplier; count_item = «Da contare».
CREATE TABLE supplier_plan (
  entity_code  smallint PRIMARY KEY,
  payload      jsonb NOT NULL,
  created_by   text,
  updated_at   timestamptz NOT NULL DEFAULT now()
);
--> statement-breakpoint
CREATE TABLE supplier_list (
  id           serial PRIMARY KEY,
  entity_code  smallint NOT NULL,
  supplier     text NOT NULL,
  status       text NOT NULL DEFAULT 'draft',
  sent         jsonb,
  sent_at      timestamptz,
  sent_by      text,
  office       jsonb,
  office_at    timestamptz,
  created_at   timestamptz NOT NULL DEFAULT now(),
  updated_at   timestamptz NOT NULL DEFAULT now()
);
--> statement-breakpoint
CREATE UNIQUE INDEX supplier_list_open ON supplier_list (entity_code, supplier) WHERE status <> 'ordered';
--> statement-breakpoint
CREATE INDEX supplier_list_updated ON supplier_list (updated_at);
--> statement-breakpoint
CREATE TABLE supplier_list_line (
  list_id      integer NOT NULL REFERENCES supplier_list(id) ON DELETE CASCADE,
  ean          text NOT NULL,
  name         text NOT NULL DEFAULT '',
  boxes        integer NOT NULL DEFAULT 0,
  ok           boolean NOT NULL DEFAULT false,
  reason       text,
  updated_by   text,
  updated_at   timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (list_id, ean)
);
--> statement-breakpoint
CREATE TABLE count_item (
  entity_code  smallint NOT NULL,
  ean          text NOT NULL,
  name         text NOT NULL DEFAULT '',
  added_by     text,
  created_at   timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (entity_code, ean)
);
