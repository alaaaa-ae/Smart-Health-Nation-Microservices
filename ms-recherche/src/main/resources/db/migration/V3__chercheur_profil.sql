-- =============================================================================
-- Profil professionnel du chercheur dans ms-recherche.
-- La clé est l'identifiant unique (uid/sub) du JWT émis par ms-identite-ins.
-- Aucune copie du nom, de l'e-mail ni du mot de passe : ces données restent
-- chez le groupe INS.
-- =============================================================================

CREATE TABLE IF NOT EXISTS recherche.chercheur (
    -- Identifiant unique = "uid" claim du JWT INS (String.valueOf(users.id))
    uid                 VARCHAR(100)    PRIMARY KEY,

    -- Profil professionnel (renseigné par le chercheur à la première connexion)
    organisme           VARCHAR(255)    NOT NULL,
    fonction            VARCHAR(255)    NOT NULL,
    specialite          VARCHAR(255),
    diplome             VARCHAR(255),
    orcid               VARCHAR(50),
    telephone           VARCHAR(30),

    -- Dates de gestion (jamais de date de naissance ni données nominatives INS)
    date_creation       TIMESTAMPTZ     NOT NULL DEFAULT now(),
    date_mise_a_jour    TIMESTAMPTZ     NOT NULL DEFAULT now()
);

COMMENT ON TABLE  recherche.chercheur IS
    'Profil professionnel du chercheur. uid = identifiant INS du JWT. Aucune donnée nominative copiée.';
COMMENT ON COLUMN recherche.chercheur.uid IS
    'Valeur du claim "uid" (sub de INS). Lien immuable avec le compte INS.';
