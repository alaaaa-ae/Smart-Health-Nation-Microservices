# Abonnements et notifications

L'abonnement aux alertes est disponible depuis la page « Alertes » du portail. Un bouton « M'abonner aux alertes » ouvre le formulaire ; il reste visible même quand aucune alerte n'est publiée.

## Les canaux disponibles

Deux canaux sont proposés dans le formulaire : SMS et e-mail.

Chaque canal demande une coordonnée : un numéro de téléphone pour le SMS, une adresse e-mail pour l'e-mail. Ces coordonnées restent sur ce navigateur et ne servent qu'aux alertes de démonstration.

## Comment s'abonner

Dans le formulaire, le citoyen choisit :

- sa zone, dans la liste de démonstration de six provinces proposée par le portail (Tétouan, Rabat, Casablanca, Fès, Marrakech, Tanger) ; cette liste est un catalogue de démonstration, pas la liste officielle de Pharmacy Sentinel ;
- la langue de réception, qui reprend par défaut la langue du portail ;
- le canal (SMS ou e-mail), puis la coordonnée correspondante (numéro ou adresse).

Il valide avec le bouton « Recevoir les alertes de ma province ». Un seul envoi est possible pendant le traitement. En cas d'erreur, ses choix restent en place pour réessayer.

Après validation, la confirmation rappelle la zone, la langue et le canal, et affiche le statut renvoyé par le serveur.

## Ce qui se passe après l'abonnement

Le statut est fixé par le serveur :

- **SMS et e-mail** : l'abonnement est créé directement au statut « actif » (ACTIVE). Le consentement est enregistré à la création et les envois sont simulés : il n'y a donc aucune vérification de coordonnée à attendre. La confirmation affiche « Abonnement actif. ».

Le portail n'affiche que le statut renvoyé par le serveur, jamais un statut deviné dans le navigateur.

L'abonnement est terminé une fois la confirmation affichée : la page Alertes ne présente ni liste d'abonnements, ni boîte de notifications, ni bouton de désabonnement. L'abonnement reste enregistré côté serveur et associé à ce navigateur, mais le portail n'en affiche plus rien après un rechargement.

## Ce qui est envoyé

Aucun message n'est réellement envoyé aujourd'hui. Les envois sont simulés : le système enregistre l'événement côté serveur, mais aucun SMS n'arrive sur un téléphone et aucun e-mail n'arrive dans une boîte mail. Rien n'est affiché dans le navigateur au-delà de la confirmation d'abonnement.

## Les alertes qui déclenchent une notification

Une notification est créée côté serveur pour chaque abonnement actif dont la zone correspond à l'alerte traitée. Une alerte d'une autre zone ne crée aucune notification. Une alerte non validée ne crée aucune notification. Rejouer la même alerte ne crée pas de doublon, et un abonnement supprimé ne reçoit plus de notification.

Tant que la liaison avec Pharmacy Sentinel n'est pas activée, aucune alerte réelle n'est reçue et aucune notification réelle n'est produite.
