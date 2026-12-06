package ma.healthnation.pharmacy.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import ma.healthnation.pharmacy.entity.MedicationEntity;
import org.springframework.jdbc.core.DataClassRowMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class MedicationRepository {
    private final JdbcTemplate jdbc;
    private final DataClassRowMapper<MedicationEntity> mapper = new DataClassRowMapper<>(MedicationEntity.class);

    public MedicationRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<MedicationEntity> search(String code, String name, String productClass,
                                        Boolean ordonnanceRequise, Boolean active) {
        return jdbc.query("""
                SELECT * FROM medication_catalog
                WHERE code = COALESCE(?, code)
                  AND (strpos(lower(brand_name), lower(?)) > 0
                       OR strpos(lower(international_nonproprietary_name), lower(?)) > 0)
                  AND lower(product_class) = COALESCE(lower(?), lower(product_class))
                  AND ordonnance_requise = COALESCE(?, ordonnance_requise)
                  AND active = COALESCE(?, active)
                ORDER BY brand_name, system, code
                """, mapper, code, name, name, productClass, ordonnanceRequise, active);
    }

    public Optional<MedicationEntity> find(UUID id) {
        return jdbc.query("SELECT * FROM medication_catalog WHERE id = ?", mapper, id).stream().findFirst();
    }

    public Optional<MedicationEntity> findByReference(String system, String code) {
        return jdbc.query("SELECT * FROM medication_catalog WHERE system = ? AND code = ?",
                mapper, system, code).stream().findFirst();
    }

    public Optional<MedicationEntity> insert(MedicationEntity item) {
        return jdbc.query("""
                INSERT INTO medication_catalog
                    (id, system, code, international_nonproprietary_name, brand_name, strength,
                     pharmaceutical_form, atc_code, dispensing_unit, product_class, ordonnance_requise)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (system, code) DO NOTHING
                RETURNING *
                """, mapper, item.id(), item.system(), item.code(), item.internationalNonproprietaryName(),
                item.brandName(), item.strength(), item.pharmaceuticalForm(), item.atcCode(),
                item.dispensingUnit(), item.productClass(), item.ordonnanceRequise()).stream().findFirst();
    }

    public Optional<MedicationEntity> update(MedicationEntity item) {
        return jdbc.query("""
                UPDATE medication_catalog
                SET international_nonproprietary_name = ?, brand_name = ?, strength = ?,
                    pharmaceutical_form = ?, atc_code = ?, dispensing_unit = ?, product_class = ?,
                    ordonnance_requise = ?
                WHERE id = ? RETURNING *
                """, mapper, item.internationalNonproprietaryName(), item.brandName(), item.strength(),
                item.pharmaceuticalForm(), item.atcCode(), item.dispensingUnit(), item.productClass(),
                item.ordonnanceRequise(), item.id()).stream().findFirst();
    }

    public Optional<MedicationEntity> setActive(UUID id, boolean active) {
        return jdbc.query("UPDATE medication_catalog SET active = ? WHERE id = ? RETURNING *",
                mapper, active, id).stream().findFirst();
    }
}
