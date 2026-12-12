package com.g3.msrecherche.dto.perimetre;

/**
 * Régions couvertes par l'entrepôt OMOP (schémas region_fes, region_rabat, region_tanger).
 * Le code est la valeur de la colonne "region" des vues recherche_vues.
 */
public enum Region {
    TANGER_TETOUAN_AL_HOCEIMA("tanger", "Tanger-Tétouan-Al Hoceïma"),
    FES_MEKNES("fes", "Fès-Meknès"),
    RABAT_SALE_KENITRA("rabat", "Rabat-Salé-Kénitra");

    private final String code;
    private final String libelle;

    Region(String code, String libelle) {
        this.code = code;
        this.libelle = libelle;
    }

    /** Code utilisé par les vues agrégées de l'entrepôt. */
    public String code() {
        return code;
    }

    /** Libellé officiel de la région. */
    public String libelle() {
        return libelle;
    }
}
