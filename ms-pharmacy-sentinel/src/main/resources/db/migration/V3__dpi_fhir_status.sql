alter table dispensation_transaction rename column dpi_publication to dpi_status;

-- A previous Kafka publication cannot attest that G4 committed the write.
update dispensation_transaction set dpi_status = 'LEGACY_A_VERIFIER';
