# Frontend Pharmacy Sentinel

Depuis ce dossier, lancer `npm.cmd install` puis `npm.cmd run dev` sous Windows.
Vite transmet les appels à Pharmacy Sentinel sur le port 8004 par défaut.

- `src/main.jsx` monte l’application React et importe le thème commun.
- `src/app/App.jsx` enregistre les modules de navigation.
- `src/shared/` regroupe le layout, le thème, l’authentification, les appels HTTP et les composants réutilisables.
- `src/features/officines/` contient les routes, les pages, les composants et les styles propres aux officines.

Pour ajouter un module, créer un dossier dans `src/features/` et enregistrer sa fonction de navigation dans `src/app/App.jsx`. Cette fonction reçoit le chemin de la page et retourne le composant à afficher ou `null` lorsque le chemin appartient à un autre module. Placer les composants spécifiques dans le dossier du module et réutiliser `shared` pour les éléments communs.
