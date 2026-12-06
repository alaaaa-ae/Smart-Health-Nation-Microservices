# Fiche — formulations naturelles de locuteurs

Objectif : recueillir, avant toute modification du lexique, des phrases telles que
des personnes les écriraient vraiment dans le chat du portail. Ces phrases sont
mises de côté et évaluées sur la version actuelle de l'assistant. Elles ne
servent à enrichir le lexique qu'après cette mesure, sinon le test ne prouverait
plus rien.

Durée : environ 15 minutes. Une seule personne par fiche.

## Consignes à lire à la personne

1. Écrivez comme dans un vrai chat : fautes, abréviations et mélange de langues
   sont normaux. N'écrivez pas un français scolaire si vous ne l'écririez pas
   ainsi au téléphone.
2. Une phrase par sujet, la première qui vous vient.
3. **N'écrivez aucune donnée personnelle ni médicale** : pas de nom, pas de
   numéro, pas de ville précise, pas de symptôme, pas de médicament, pas de
   diagnostic. Uniquement des questions sur le portail.
4. Indiquez la variété que vous parlez et l'écriture que vous utilisez
   naturellement (lettres latines ou lettres arabes).

## En-tête

| Champ | Réponse |
|---|---|
| Date | |
| Variété parlée | darija (arabizi) / darija (lettres arabes) / tarifit / tamazight du Moyen Atlas / tachelhit / hassanya / arabe standard / français |
| Écriture habituelle au clavier | lettres latines / lettres arabes / tifinagh |
| Accord pour réutiliser les phrases de façon anonyme | oui / non |

## Les 8 sujets

Pour chaque ligne, écrire la question que vous poseriez au chat, sans la
corriger.

| Sujet | Votre phrase |
|---|---|
| 1. À quoi sert le portail ? | |
| 2. Dans quelles langues peut-on lire le portail, et comment changer de langue ? | |
| 3. Comment voir les alertes de sa région ? | |
| 4. Comment chercher une pharmacie ou un médicament ? | |
| 5. Comment s'abonner aux alertes, et comment se désabonner ? | |
| 6. Comment fonctionne l'assistant, et cite-t-il ses sources ? | |
| 7. Que refuse de faire l'assistant ? | |
| 8. Où trouver les contacts et les numéros d'urgence du portail ? | |

## Deux relances (comme après une première réponse)

| Situation | Votre phrase |
|---|---|
| Vous n'avez pas compris la réponse | |
| Vous voulez d'abord lire les alertes, pas vous abonner | |

## Note pour l'équipe (ne pas montrer à la personne)

- Ces phrases sont un jeu réservé : elles ne doivent pas être copiées dans
  `tests/` ni dans le lexique avant d'avoir été passées sur la version courante
  avec `scripts/evaluate_utterances.py`.
- La relecture porte sur la variété réellement attestée par la fiche, pas sur
  « le tamazight » en général : tarifit, tamazight du Moyen Atlas, tachelhit et
  hassanya ne sont pas couverts par les documents actuels.
