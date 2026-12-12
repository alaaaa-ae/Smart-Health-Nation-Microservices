-- Hospital Discharge owns the prepared final FHIR snapshot. Additive and preserves existing workflow rows.
USE discharge_db;

ALTER TABLE discharge_workflows
    ADD COLUMN final_bundle_json LONGTEXT NULL AFTER invoice_status;
