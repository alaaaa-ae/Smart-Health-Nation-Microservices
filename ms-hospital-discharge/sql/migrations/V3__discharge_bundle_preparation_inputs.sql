-- G5 Discharge captures source data while the treating physician's G1 JWT is present.
-- This allows post-departure assembly without reusing a receptionist token or storing JWTs.
USE discharge_db;

ALTER TABLE discharge_workflows
    ADD COLUMN final_bundle_inputs_json LONGTEXT NULL AFTER final_bundle_json;
