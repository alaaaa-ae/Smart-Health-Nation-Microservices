package com.g1.msidentiteins.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.LocalDate;

/**
 * Simulated DGSN register of national ID cards (CNIE), used to verify a CNIE before qualifying an
 * identity (LOT 3: {@code DgsnService}, {@code GET /api/v1/ins/mock-dgsn/verify}). Mock data only: a CNIE
 * absent from this table is answered as NOT_FOUND.
 */
@Entity
@Table(name = "dgsn_citizen")
public class DgsnCitizen {

    /** CNIE number (primary key). */
    @Id
    @Column(length = 16)
    private String cnie;

    /** Status of the card in the register (valid, declared stolen...). */
    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private DgsnVerificationStatus status;

    /** Family name on the card. */
    @Column(length = 80)
    private String nom;

    /** First name on the card. */
    @Column(length = 80)
    private String prenom;

    /** Date of birth on the card. */
    private LocalDate dateNaissance;

    /** Sex on the card ({@code M} / {@code F}). */
    @Column(length = 16)
    private String sexe;

    /**
     * Opaque DGSN subject ({@code sub}) returned after a successful card login. Null when this row is
     * only a revocation entry and no virtual card was enrolled.
     */
    @Column(name = "sub_dgsn", length = 64)
    private String subDgsn;

    /** Base64 X.509 SubjectPublicKeyInfo of the virtual card. The private key is never stored. */
    @Column(name = "public_key_spki", length = 300)
    private String publicKeySpki;

    /** Place of birth released on the consent screen. */
    @Column(name = "lieu_naissance", length = 80)
    private String lieuNaissance;

    public String getCnie() {
        return cnie;
    }

    public void setCnie(String cnie) {
        this.cnie = cnie;
    }

    public DgsnVerificationStatus getStatus() {
        return status;
    }

    public void setStatus(DgsnVerificationStatus status) {
        this.status = status;
    }

    public String getNom() {
        return nom;
    }

    public void setNom(String nom) {
        this.nom = nom;
    }

    public String getPrenom() {
        return prenom;
    }

    public void setPrenom(String prenom) {
        this.prenom = prenom;
    }

    public LocalDate getDateNaissance() {
        return dateNaissance;
    }

    public void setDateNaissance(LocalDate dateNaissance) {
        this.dateNaissance = dateNaissance;
    }

    public String getSexe() {
        return sexe;
    }

    public void setSexe(String sexe) {
        this.sexe = sexe;
    }

    public String getSubDgsn() {
        return subDgsn;
    }

    public void setSubDgsn(String subDgsn) {
        this.subDgsn = subDgsn;
    }

    public String getPublicKeySpki() {
        return publicKeySpki;
    }

    public void setPublicKeySpki(String publicKeySpki) {
        this.publicKeySpki = publicKeySpki;
    }

    public String getLieuNaissance() {
        return lieuNaissance;
    }

    public void setLieuNaissance(String lieuNaissance) {
        this.lieuNaissance = lieuNaissance;
    }
}
