-- Filled only for STOCK_CHANGED; older rows and other events stay NULL.
ALTER TABLE audit_events ADD COLUMN old_quantity INT;
ALTER TABLE audit_events ADD COLUMN new_quantity INT;
