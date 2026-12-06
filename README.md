# Gestion administrative enfants

Appli Android pour gérer au même endroit le quotidien scolaire des enfants :
- le **bus** (demandes au Service à la Demande TAC) ;
- la **cantine** (portail famille) ;
- le **covoiturage** du retour, partagé entre plusieurs familles ;
- le **collège** : emploi du temps, cours annulés, devoirs, notes, vie scolaire et messages (Skolengo), regroupés dans une page en onglets.
- l'**école primaire** (ENT ONE, comme l'appli ONE Pocket) : carnet de liaison, cahier de textes, actualités et messagerie.

Elle existe en trois versions, publiées à chaque mise à jour :

| Fichier | Nom sur le téléphone | Pour qui |
|---|---|---|
| `ResaSAD.apk` | Gestion administrative enfants | avec le lien vers l'appli Planning Commandes (planning professionnel) |
| `GestionEnfants-sans-planning.apk` | Gestion enfants (sans planning) | tout le reste, sans aucun accès au planning professionnel |
| `GestionEnfants-admin.apk` | Gestion enfants (admin) | tout, plus la page **Administration** : ajouter ou retirer les personnes du covoiturage et leur préparer un fichier de profil |

Elles peuvent être installées sur le même téléphone.

---

## Installer

1. Télécharge le fichier `.apk` sur le téléphone, depuis la page **Releases** du dépôt (version « dernière »).
2. Ouvre-le. Android demande d'**autoriser l'installation depuis cette source** : accepte.
3. Si Play Protect affiche un avertissement, touche **Plus de détails**, puis **Installer quand même**. C'est normal pour une appli qui ne vient pas du Play Store.

Il faut **Android 6 ou plus récent**. Sur un appareil ancien (Android 6 ou 7), mets d'abord à jour « Android System WebView » depuis le Play Store : l'appli affiche ses pages avec.

Ensuite, l'appli **se met à jour toute seule** : au démarrage, elle propose chaque nouvelle version et ses nouveautés, et les réglages sont conservés.

## Premier réglage

Tout se fait dans **⚙️ Réglages**. Chaque catégorie s'ouvre d'une touche. La page **❓ Aide**, en haut des Réglages, montre ce qui est déjà réglé et explique chaque étape.

1. **🚌 Bus**
   - prénom de l'enfant et trajet habituel (ligne, arrêts) ;
   - ton identité pour les demandes ;
   - si tu veux, la boîte mail qui reçoit les réponses de la compagnie.
2. **🍽️ Portail cantine** : identifiant et mot de passe du portail famille. L'adresse du portail est déjà remplie.
3. **🚗 Covoiturage** (facultatif) :
   - adresse du Synology (WebDAV en HTTPS), compte, dossier partagé et code commun ;
   - les réveils.
4. **🗓️ Lien avec mon planning**, seulement dans la version avec planning.
5. **🔒 Sécurité et sauvegarde** : verrouillage par empreinte, sauvegarde chiffrée des réglages, et **import d'un profil** fourni par l'administrateur (il règle d'un coup le covoiturage, l'adresse du portail cantine et l'établissement Skolengo).
6. Ajoute le **widget** sur l'écran d'accueil du téléphone.

Les identifiants et mots de passe restent sur le téléphone, chiffrés par Android. Seul le fichier du covoiturage est partagé : il est chiffré avec le code commun et rangé sur ton propre Synology.

## Ce que fait l'appli

### Accueil
- Un résumé du jour : cantine, bus confirmés des 3 prochains jours, retour (qui va chercher les enfants), heures de cours.
- Des tuiles pour aller à la Cantine, au Bus, au Covoiturage et à l'Emploi du temps.
- Couleurs par rubrique, plusieurs thèmes au choix (clair ou sombre), dont « Moderne » et « Moderne sombre ». L'APK administrateur a ses propres couleurs (ardoise et ambre), un bandeau « Mode administrateur » et une icône à bouclier.

### Bus
- Le formulaire envoie exactement la même demande que le site officiel. Il se remplit tout seul avec le trajet habituel, et un écran de vérification s'affiche avant chaque envoi.
- **Trajets favoris** : une touche remplit tout, horaire compris. L'appli propose d'enregistrer un trajet complet.
- **Suivi des réservations** : l'appli lit les mails de la compagnie (IMAP, lecture seule) et marque la demande ⏳ en attente, ✅ confirmée ou ❌ refusée.
- **Forcer un jour** : pour une réservation faite par téléphone, ou si un mail n'a pas été reconnu.
- **Boîtes mail compatibles** : Free, Orange, SFR, Bouygues, La Poste, Gmail, Yahoo, iCloud, GMX, Infomaniak, ou tout fournisseur qui propose l'IMAP sécurisé. Les boîtes Microsoft (Outlook, Hotmail, Live, MSN) ne fonctionnent pas : Microsoft refuse la connexion par mot de passe.

### Cantine
- Le mois en un coup d'œil. Touche un jour pour réserver, ou un jour réservé pour annuler, puis **Valider**.
- **En lot** : réserver ou annuler d'un coup les jours de la semaine choisis du mois affiché.
- **Menus** : le bouton apparaît si le portail publie une page de menus.
- **Surveillance** : l'appli vérifie régulièrement les réponses du portail et prévient en cas de changement.
- **Jours habituels** : retenus une fois, puis « ⭐ Préparer le mois prochain » sélectionne toutes les réservations du mois suivant, à valider.
- **Version avec planning** : des conseils de réservation ou d'annulation selon le planning professionnel. C'est toujours toi qui valides.

### Covoiturage (plusieurs familles, plusieurs téléphones)
- **Pour chaque jour** : « Je les récupère », « Je ne peux pas », « 👤 Quelqu'un d'autre », « 🚌 Rentre en bus » (sans réservation), « 🏫 Pas d'école ». Tout le monde est prévenu par notification.
- **⚖️ Équité** : nombre de trajets de chacun ce mois-ci, et suggestion de la personne la moins sollicitée sur un jour libre.
- **🔁 Échanges** : proposer d'échanger un de ses jours contre celui d'une autre personne, qui accepte ou refuse d'une touche.
- **👥 Personnes** : ajouter quelqu'un qui n'a pas l'appli, modifier ou retirer n'importe quel membre (prénom, initiales, photo).
- **🎒 Heures de sortie** : heures de fin des cours en semaines A et B.
- **Vacances scolaires** (zone B) : mises à jour chaque semaine depuis l'open data de l'Éducation nationale. Les jours fériés sont calculés.
- **Bus confirmé** : le jour passe automatiquement en « prend le bus ».
- **⏰ Deux réveils** avant chacun de ses jours (par exemple 30 puis 10 minutes avant la sortie), avec une puissance au choix pour chacun : doux, normal ou fort.
- **Version avec planning** : se déclarer automatiquement indisponible quand on travaille à l'heure de sortie (en option).
- **🔔 Le soir** : rappel à celui qui va chercher les enfants le lendemain, ou alerte s'il n'y a personne. **Le dimanche soir** : résumé de la semaine (cantine, bus, covoiturage). Désactivables.
- **Heure de sortie** : avec Skolengo connecté sur un téléphone, les fins de journée réelles sont partagées avec tout le covoiturage. Si le dernier cours est annulé, la page propose d'avancer l'heure (c'est toi qui confirmes).

### Professeurs absents (Skolengo)
- **Connexion** : Réglages › 🧑‍🏫 Skolengo, chercher l'établissement puis se connecter avec son compte parent sur la page de l'établissement, comme dans l'appli Skolengo. L'appli ne voit jamais le mot de passe : elle garde seulement des jetons de connexion, chiffrés par Android.
- **Vérification** : toutes les 30 minutes environ, l'appli lit l'emploi du temps des 14 prochains jours. Elle envoie une **notification** quand un cours est barré (professeur absent).
- **Affichage** : les cours annulés sont listés et barrés dans la page **Collège** (onglet Cours), et signalés dans le résumé du jour.
- **Emploi du temps réel** : les cours des 14 prochains jours (salle, professeur) remplacent la saisie à la main.
- **Sortie plus tôt** : notification quand le dernier cours d'un jour est annulé ; le covoiturage propose la nouvelle heure sans la changer tout seul.
- **Devoirs** : sous les cours du jour où ils sont à rendre, avec un rappel le soir pour le lendemain.
- **Messages du collège** : notification des nouveaux messages de la messagerie Skolengo, liste des derniers messages ; touche un message pour le lire en entier, télécharger ses pièces jointes et y répondre.
- **Notes** : notification à chaque nouvelle note, avec la moyenne de la matière ; dernières notes et moyenne générale dans la page Collège (onglet Notes).
- **Vie scolaire** : absences, retards, observations (positives ou à améliorer) et punitions, avec une alerte à chaque nouveauté.
- **Technique** : connexion OpenID Connect propre à l'établissement, puis l'API de l'appli mobile Skolengo (`api.skolengo.com/api/v1/bff-sko-app`, non officielle, décrite par le projet libre `scolengo-api`). Lecture seule.

### Emploi du temps
- Les cours jour par jour, avec semaines A et B, récréations, pause déjeuner et heure de sortie.
- Il se saisit en texte, ou s'**importe depuis un fichier `.txt`** gardé sur le téléphone. L'emploi du temps n'est donc jamais publié dans ce dépôt.
- Format : le nom du jour, puis une ligne par cours, par exemple `08h00-08h55 Mathématiques · Salle 15B [A]`. `[A]` ou `[B]` marque un cours d'une seule semaine. Une ligne `# Référence semaines A/B : semaine du JJ/MM/AAAA = A` permet de retrouver la semaine en cours.

### Widget
- Un calendrier réglable (taille, opacité, nombre de jours) : cantine, bus confirmé, et initiales de la personne qui fait le covoiturage.

### Administration (version admin)
- **Connexion au NAS** (DSM 7.2 et plus récent, avec la connexion chiffrée « Noise » de l'interface web) : le mot de passe administrateur n'est jamais enregistré ; la connexion reste ouverte 15 minutes.
- **Réglages communs**, saisis une fois et enregistrés chiffrés : adresse WebDAV, code de partage, dossier et groupe du covoiturage, portail cantine, établissement Skolengo.
- **Ajouter une personne** à partir de son prénom : création du compte, ajout au groupe, Lecture/Écriture sur le dossier (permissions normales **et autorisations de partage avancées**), accès limité au seul WebDAV, test d'écriture, puis **fichier de profil chiffré** à lui envoyer avec un mot de passe à part.
- **Personnes du covoiturage** : nouveau fichier (nouveau mot de passe), dépannage (droits réels et correction en un geste), suppression. Les comptes administrateurs ne sont jamais touchés.
- **À savoir** : sur Synology, les « autorisations de partage avancées » d'un dossier s'ajoutent aux permissions normales pour WebDAV. Un compte autorisé dans les permissions normales mais absent des autorisations avancées ne voit pas le dossier (erreur 405 à l'écriture). L'appli règle les deux.

### Sécurité et sauvegarde
- **Verrouillage** par empreinte, visage ou code du téléphone, à l'ouverture et après une minute en arrière-plan.
- **Sauvegarde chiffrée** de tous les réglages, avec un mot de passe que tu choisis, sur le Synology ou dans un fichier.
- **Sauvegarde automatique** chaque semaine sur le Synology, en option.
- **Restauration** sur un nouveau téléphone avec le même mot de passe. Sans lui, personne ne peut relire la sauvegarde.
- **🩺 État de l'appli** : ce qui marche et ce qui coince (permissions Android, covoiturage, cantine, mail du bus, Skolengo, sauvegarde), avec un bouton pour corriger.

## Pour les développeurs

- **Technique** : appli Android en Java, sans bibliothèque externe. L'interface est une seule page web (`app/src/main/assets/index.html`) affichée dans une WebView et reliée au code Java (`fr.tac.sad`).
- **Compilation** : GitHub Actions compile à chaque envoi sur `main` (`.github/workflows/build.yml`) et publie :
  - la release `apk` (« Version N (x.y.z) — dernière »), utilisée par la mise à jour automatique ;
  - une release `vX.Y.Z` permanente pour chaque version, avec ses notes tirées du `CHANGELOG.md`.
- **Nouvelle version** : change `version.txt`, puis ajoute dans `CHANGELOG.md` une partie `## X.Y.Z — JJ/MM/AAAA` avec le même numéro.
- **Données personnelles** : aucune ne doit être mise dans le dépôt (identifiants, emploi du temps, adresses). Elles se saisissent ou s'importent dans l'appli, sur le téléphone.

## Si un site change

L'appli utilise les mêmes adresses internes que le site du bus TAC et que le portail famille. Si l'un d'eux change, une fonction peut cesser de marcher : il faudra alors mettre l'appli à jour.
