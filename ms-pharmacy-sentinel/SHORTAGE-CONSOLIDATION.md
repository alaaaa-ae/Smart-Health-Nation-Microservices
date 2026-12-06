# Territorial shortage consolidation

The service aggregates active shortage reports by the region, province, or commune assigned to each pharmacy in the M1 pharmacy registry.

## API

`GET /api/v1/sentinel/shortages/consolidations?level=REGION`

The JWT must contain `ADMIN_PHARMACIE` in its `roles` list. `level` is required and accepts `REGION`, `PROVINCE`, or `COMMUNE`. To restrict the result to one medication, provide both `medicationSystem` and `medicationCode`.

Example:

```http
GET /api/v1/sentinel/shortages/consolidations?level=PROVINCE&medicationSystem=urn:demo:medications&medicationCode=MED-001
Authorization: Bearer <token>
```

The response contains calculation time, territory source, count of pharmacies whose registry record could not be resolved, and counts by territory and medication. Parent codes disambiguate territories whose local codes may repeat. If M1 has not supplied territory names, the code is used as the display name.

## Data source

The default provider is `RegistryTerritoryDirectory`. It resolves shortage `pharmacy_code` values against `pharmacy_office.code` and reads `region_code`, `province_code`, and `commune_code` from the M1-managed pharmacy record. This is a local read from the pharmacy registry tables in the same service database; no per-report M1 network call is made.

The migration `V6__pharmacy_territories.sql` currently labels the seeded province/region codes as demo data. Confirm and replace those codes with the authoritative territory catalogue before treating consolidations as official geographic statistics. The current M1 schema does not store region/province/commune display names, so the response uses codes as names.

Select the provider with `PHARMACY_TERRITORY_PROVIDER`:

- `registry` (default) reads persisted pharmacy office territories.
- `demo` uses the configuration-backed `DemoTerritoryDirectory`, useful for isolated demonstrations before office records are populated.

When using the `dpi-demo` profile, set `PHARMACY_TERRITORY_PROVIDER=demo` to use its three configured demo offices. The standard `.env.example` selects `registry`.

## Current aggregation rules

- Only shortage reports with status `REPORTED` are included; resolved reports are excluded.
- An office is counted once per medication because the active-shortage constraint prevents duplicate active reports for the same office and medication.
- This is a current snapshot: there is no time window, severity threshold, national confirmation, or citizen publication rule.
- Reports whose pharmacy code has no matching office record or no usable code at the requested level are counted in `unmappedPharmacyCount`.

These rules describe reported shortage activity; they do not establish an officially confirmed territorial shortage. Any observation windows, validation thresholds, and human review rules remain product decisions.
