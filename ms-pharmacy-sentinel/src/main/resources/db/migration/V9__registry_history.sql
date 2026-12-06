CREATE TABLE pharmacy_registry_history (
    id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    registry_kind TEXT NOT NULL CHECK (registry_kind IN ('office', 'medication')),
    registry_id TEXT NOT NULL,
    operation TEXT NOT NULL CHECK (operation IN ('CREATED', 'UPDATED', 'DEACTIVATED', 'REACTIVATED')),
    actor TEXT NOT NULL,
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    previous_values JSONB,
    current_values JSONB NOT NULL
);

CREATE INDEX pharmacy_registry_history_reference
    ON pharmacy_registry_history (registry_kind, registry_id, id DESC);

CREATE FUNCTION audit_pharmacy_registry() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    before_values JSONB;
    after_values JSONB := to_jsonb(NEW);
    change_operation TEXT := 'CREATED';
BEGIN
    IF TG_OP = 'UPDATE' THEN
        before_values := to_jsonb(OLD);
        IF before_values = after_values THEN
            RETURN NEW;
        END IF;
        change_operation := 'UPDATED';
        IF OLD.active IS DISTINCT FROM NEW.active THEN
            change_operation := CASE WHEN NEW.active THEN 'REACTIVATED' ELSE 'DEACTIVATED' END;
        END IF;
    END IF;

    INSERT INTO pharmacy_registry_history
        (registry_kind, registry_id, operation, actor, previous_values, current_values)
    VALUES (TG_ARGV[0], after_values ->> TG_ARGV[1], change_operation,
            COALESCE(NULLIF(current_setting('pharmacy.registry_actor', true), ''), 'system'),
            before_values, after_values);
    RETURN NEW;
END;
$$;

CREATE TRIGGER pharmacy_office_history
    AFTER INSERT OR UPDATE ON pharmacy_office
    FOR EACH ROW EXECUTE FUNCTION audit_pharmacy_registry('office', 'code');

CREATE TRIGGER medication_catalog_history
    AFTER INSERT OR UPDATE ON medication_catalog
    FOR EACH ROW EXECUTE FUNCTION audit_pharmacy_registry('medication', 'id');
