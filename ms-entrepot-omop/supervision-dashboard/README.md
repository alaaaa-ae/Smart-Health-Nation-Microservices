# Supervision Dashboard — `ms-entrepot-omop`

Interface de supervision du super administrateur pour le Health Data Hub (`ms-entrepot-omop`), reprenant le style de `space-selector-ui` :
- **Activité des services** : état des sources, indicateurs collectés et historique (`/api/v1/entrepot/supervision/*`).
- **Health Data Hub** : indicateurs analytiques agrégés (`/api/v1/entrepot/supervision/hub`).
- **Qualité des données** : rapports de qualité (`/api/v1/entrepot/quality/reports`).
- **Volumes par région** : volumétrie des schémas OMOP (`/api/v1/entrepot/stats`).

Toutes les requêtes visent le préfixe `/api/v1/entrepot` de `ms-entrepot-omop` (la gateway ne réécrit pas les chemins).

L'accès est réservé au rôle `SUPER_ADMIN` (ou `ROLE_SUPER_ADMIN`), via la connexion OIDC de `ms-identite-ins`.

## Installation

```bash
cd ms-entrepot-omop/supervision-dashboard
npm install
```

## Authentification (OIDC + PKCE)

Le tableau de bord s'authentifie auprès de `ms-identite-ins` via l'`api-gateway` en **OAuth2 authorization code + PKCE (S256)**, avec un client public (sans secret) :

1. **Redirection automatique** vers la page de connexion de l'identité (CIN + code à usage unique) dès qu'aucune session valide n'est trouvée : il n'y a pas d'écran « Se connecter », seulement un message « Redirection vers la connexion… ».
2. Le navigateur revient sur `/auth/callback`, où le code est échangé contre un jeton d'accès, un refresh token (à rotation : chaque refresh token ne sert qu'une fois) et un `id_token`.
3. Les jetons sont conservés dans `sessionStorage` (onglet courant uniquement).
4. Un jeton d'accès sans rôle `SUPER_ADMIN` (ou `ROLE_SUPER_ADMIN`) affiche l'écran **Accès réservé au super admin**, avec pour seul bouton **Se déconnecter**.

**Garde-fou anti-boucle :** si le fournisseur d'identité renvoie une erreur (paramètre `error` dans l'URL, `state` invalide, échec de l'échange du code), un écran d'erreur s'affiche avec le message et un bouton **Réessayer** — sans nouvelle redirection automatique.

Le refresh token est renouvelé automatiquement une minute avant l'expiration du jeton d'accès ; deux appels simultanés ne déclenchent qu'une seule requête de refresh. Le bouton **Se déconnecter** révoque le refresh token et met fin à la session d'identité (OIDC logout).

## Lancement en développement

Le serveur Vite écoute sur le port **5175** (`strictPort: true`) et proxifie `/api/v1/entrepot` vers `http://localhost:8006` (FastAPI `ms-entrepot-omop`), **sans réécriture de chemin** :

```bash
npm run dev
```

Puis ouvrir `http://localhost:5175`.

## Variables d'environnement

Copier `.env.example` vers `.env` pour adapter la configuration (voir le fichier pour le détail). Aucun secret n'est requis : le client OIDC est public.

| Variable | Défaut | Rôle |
| --- | --- | --- |
| `VITE_API_BASE_URL` | `/api/v1/entrepot` | Préfixe de base des endpoints de l'API. En dev, le proxy Vite redirige `/api/v1/entrepot` vers `http://localhost:8006`. |
| `VITE_DEMO_MODE` | `false` | Si `true`, données fictives depuis `src/data/demo/` et **connexion ignorée**. |
| `VITE_GATEWAY_URL` | `http://localhost:8080` | URL publique de l'`api-gateway` / `ms-identite-ins` pour le flux OAuth2. |
| `VITE_OIDC_CLIENT_ID` | `supervision-dashboard` | Identifiant du client OIDC public (sans secret). |

Lancer en mode démonstration (sans backend ni connexion) :

```powershell
$env:VITE_DEMO_MODE="true"
npm run dev
```

## Tests et build

```bash
npm test
npm run build
```
