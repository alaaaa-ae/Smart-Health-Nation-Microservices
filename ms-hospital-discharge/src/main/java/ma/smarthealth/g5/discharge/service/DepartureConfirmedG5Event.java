package ma.smarthealth.g5.discharge.service;

/** Internal notification; the durable source of truth remains discharge_events. */
public record DepartureConfirmedG5Event(long dischargeId) {}
