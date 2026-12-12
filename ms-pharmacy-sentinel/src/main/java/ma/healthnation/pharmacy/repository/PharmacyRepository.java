package ma.healthnation.pharmacy.repository;

import java.util.List;
import java.util.Optional;

import ma.healthnation.pharmacy.entity.PharmacyEntity;
import ma.healthnation.pharmacy.entity.PharmacySector;
import org.springframework.jdbc.core.DataClassRowMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class PharmacyRepository {
    private final JdbcTemplate jdbc;

    public PharmacyRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private static final String SELECT_OFFICE = """
            SELECT code, name, address, region_code, province_code, commune_code,
                   phone, active, latitude, longitude, sector
            FROM pharmacy_office
            """;

    public List<PharmacyEntity> findAll(String query, String province, String region, Boolean active,
                                        PharmacySector sector) {
        return jdbc.query(SELECT_OFFICE + """
                WHERE (strpos(lower(name), lower(?)) > 0 OR strpos(lower(code), lower(?)) > 0)
                  AND province_code = COALESCE(?, province_code)
                  AND region_code = COALESCE(?, region_code)
                  AND active = COALESCE(?, active)
                  AND sector = COALESCE(?, sector)
                ORDER BY name, code
                """, new DataClassRowMapper<>(PharmacyEntity.class), query, query, province, region, active,
                sector == null ? null : sector.name());
    }

    public List<PharmacyEntity> findAll(String query, String province, String region, Boolean active) {
        return findAll(query, province, region, active, null);
    }

    public Optional<PharmacyEntity> findByCode(String code) {
        return jdbc.query(SELECT_OFFICE + " WHERE code = ?",
                new DataClassRowMapper<>(PharmacyEntity.class), code).stream().findFirst();
    }

    public boolean provinceBelongsToRegion(String province, String region) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM pharmacy_territory WHERE province_code = ? AND region_code = ?)
                """, Boolean.class, province, region));
    }

    public Optional<PharmacySector> findSector(String code) {
        return jdbc.query("SELECT sector FROM pharmacy_office WHERE code = ?",
                (rs, row) -> PharmacySector.valueOf(rs.getString(1)), code).stream().findFirst();
    }

    public Optional<PharmacyEntity> update(PharmacyEntity office) {
        return jdbc.query("""
                UPDATE pharmacy_office
                SET name = ?, address = ?, region_code = ?, province_code = ?, commune_code = ?,
                    phone = ?, latitude = ?, longitude = ?
                WHERE code = ?
                RETURNING *
                """, new DataClassRowMapper<>(PharmacyEntity.class), office.name(), office.address(),
                office.regionCode(), office.provinceCode(), office.communeCode(), office.phone(),
                office.latitude(), office.longitude(), office.code()).stream().findFirst();
    }

    public Optional<PharmacyEntity> setActive(String code, boolean active) {
        return jdbc.query("""
                UPDATE pharmacy_office SET active = ? WHERE code = ? RETURNING *
                """, new DataClassRowMapper<>(PharmacyEntity.class), active, code).stream().findFirst();
    }

    public record Territory(String provinceCode, String regionCode) {}

    public List<Territory> territories() {
        return jdbc.query("SELECT province_code, region_code FROM pharmacy_territory ORDER BY region_code, province_code",
                new DataClassRowMapper<>(Territory.class));
    }

    public boolean insert(PharmacyEntity office) {
        return jdbc.update("""
                INSERT INTO pharmacy_office
                (code, name, address, region_code, province_code, commune_code,
                 phone, active, latitude, longitude, sector)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (code) DO NOTHING
                """, office.code(), office.name(), office.address(), office.regionCode(),
                office.provinceCode(), office.communeCode(), office.phone(), office.active(),
            office.latitude(), office.longitude(), office.sector().name()) == 1;
    }
}
