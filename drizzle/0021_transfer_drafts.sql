-- «Nuovo trasferimento» (2026-12-12 evening): every scanner makes its own draft (several per store), another one
-- works on it only after «Lavora insieme», only the owner throws it away (kept 7 days, can be restored).
-- «Continua» opens a draft that CHANGES a registration (edits = the registration's ext_id prefix): the transfers
-- stay valid until «Aggiorna» rewrites them in one go.
-- 0020 is kept for the scanner manager (A); both only add.
ALTER TABLE store_transfer_draft DROP CONSTRAINT store_transfer_draft_pkey;
--> statement-breakpoint
ALTER TABLE store_transfer_draft ADD COLUMN id serial PRIMARY KEY;
--> statement-breakpoint
ALTER TABLE store_transfer_draft ADD COLUMN owner text NOT NULL DEFAULT '';
--> statement-breakpoint
-- no foreign key: a scanner deleted later leaves its drafts to whoever opens them
ALTER TABLE store_transfer_draft ADD COLUMN device_id integer;
--> statement-breakpoint
ALTER TABLE store_transfer_draft ADD COLUMN members jsonb NOT NULL DEFAULT '[]'::jsonb;
--> statement-breakpoint
ALTER TABLE store_transfer_draft ADD COLUMN edits text;
--> statement-breakpoint
-- a name the store gives it («Riordino Natale»); on «Registra» it goes in the transfers' note
ALTER TABLE store_transfer_draft ADD COLUMN name text NOT NULL DEFAULT '';
--> statement-breakpoint
ALTER TABLE store_transfer_draft ADD COLUMN created_at timestamptz NOT NULL DEFAULT now();
--> statement-breakpoint
ALTER TABLE store_transfer_draft ADD COLUMN deleted_at timestamptz;
--> statement-breakpoint
CREATE INDEX store_transfer_draft_entity_idx ON store_transfer_draft (entity_code);
--> statement-breakpoint
-- the store's one draft of before: kept as it is, its owner is who changed it last (device unknown: the first
-- scanner that opens it takes it)
UPDATE store_transfer_draft SET owner = coalesce(updated_by, ''), created_at = updated_at;
--> statement-breakpoint
-- a registration put back in the draft by the first «Continua» (cancelled meanwhile): valid again, the draft changes it
UPDATE store_transfer_draft d SET edits = (
  SELECT left(t.ext_id, length(t.ext_id) - 1) FROM store_transfer t
  WHERE t.from_code = d.entity_code AND t.origin = 'scanner' AND t.state = 'cancelled' AND t.note = 'riaperto sullo scanner'
  ORDER BY t.id DESC LIMIT 1);
--> statement-breakpoint
UPDATE store_transfer SET state = 'open', status = 'picked', note = NULL, updated_at = now()
WHERE origin = 'scanner' AND state = 'cancelled' AND note = 'riaperto sullo scanner';
--> statement-breakpoint
-- the program follows (its copy was cancelled): one more event, read with the transfer as it is now
INSERT INTO store_transfer_event (transfer_id, kind, entity_code, lines, colli, pallets, by_name, device, idem_key, created_at)
SELECT t.id, 'picked', t.from_code, t.picked, t.colli, t.pallets, coalesce(t.picked_by, ''), 'migration 0021', 'back-' || t.id || '-0021', now()
FROM store_transfer t
WHERE t.origin = 'scanner' AND t.picked IS NOT NULL AND t.state = 'open'
  AND EXISTS (SELECT 1 FROM store_transfer_event e WHERE e.transfer_id = t.id AND e.idem_key LIKE 'reopen-%')
ON CONFLICT (idem_key) DO NOTHING;
--> statement-breakpoint
-- the DDT list: when it was downloaded last, when the store changed the transfer after registering it
ALTER TABLE store_transfer ADD COLUMN listed_at timestamptz;
--> statement-breakpoint
ALTER TABLE store_transfer ADD COLUMN changed_at timestamptz;
