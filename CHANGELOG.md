# Journal des versions

Numérotation `MAJEURE.MINEURE.CORRECTIF` :
- **MAJEURE** : changement important (réglages à refaire, fonctionnement différent) ;
- **MINEURE** : nouvelle fonction ;
- **CORRECTIF** : correction de bug, petit ajustement.

Le numéro de version est dans `version.txt`. Chaque version publiée a sa propre page « Release » sur GitHub (`v2.0.0`…) ;
la page « Version … (dernière) » sert aux mises à jour automatiques de l'appli.

Pour publier une nouvelle version : augmenter `version.txt`, ajouter sa section ci-dessous (même numéro), puis envoyer.

## 3.34.1 — 07/12/2026

- Cantine › Réservation : le bouton « Voir les menus de la cantine » est retiré. Les menus sont dans les onglets Menu collège et Menu primaire.
- Portail famille : quand la session expire, l'appli **se reconnecte toute seule en arrière-plan** avec l'identifiant et le mot de passe enregistrés, **sans afficher le site**. Si cela échoue, un bouton **« 🔄 Se reconnecter »** relance la reconnexion d'une touche. « Se connecter sur le portail » reste disponible en secours.

## 3.34.0 — 07/12/2026

- Page **Cantine** en trois onglets : **📅 Réservation** (inchangée), **🎒 Menu collège** (Skolengo) et **🏫 Menu primaire** (ONE).
- Menus présentés **comme l'emploi du temps** : un onglet par jour (ouvert sur aujourd'hui), puis un bloc de couleur par plat avec son icône et sa catégorie (🥗 Entrée, 🍽️ Plat, 🥔 Accompagnement, 🧀 Laitage, 🍰 Dessert). Quand plusieurs menus sont publiés, un bouton par semaine permet de passer de l'un à l'autre.
- Photos de menus **remises droites automatiquement** : l'appli trouve le bon sens pendant la lecture, au collège comme au primaire. Quand le menu ne peut pas être mis en tableau, par exemple la grille mensuelle du primaire, c'est la photo droite qui s'affiche.

## 3.33.0 — 07/12/2026

- Menus du collège : correction probable du téléchargement du fichier du menu. Skolengo sert ses fichiers depuis un autre serveur, qui refusait la demande quand l'appli y joignait sa clé de connexion. L'appli suit maintenant ce renvoi sans la clé, comme le fait le téléchargement manuel.
- Toutes les pièces jointes d'un menu sont essayées, quel que soit leur nom : photo ou PDF, reconnu à son contenu.
- La carte **🍽️ Menus** passe **en haut de la page Cantine**, avec le dernier menu de chaque source déplié.
- **Accueil** : nouvelle ligne **« 🍴 Menu du collège »** dans le résumé du jour, avec les plats du jour.
- Si un menu ne peut pas être mis en tableau, une ligne « ℹ️ » en donne la raison : fichier non téléchargé, modèle de lecture pas encore prêt, jours non trouvés…

## 3.32.1 — 07/12/2026

- Menus du collège publiés en **PDF** dans Skolengo : l'appli dessine la 1re page du PDF, la lit et en fait le **tableau jour par jour**, avec l'image de la page juste en dessous. Avant, seul un bouton pour télécharger le PDF apparaissait. Le bouton reste disponible.

## 3.32.0 — 07/12/2026

- Menus de la cantine : seules sources, **Skolengo** (collège) et **ONE** (école). La source « site du collège » est retirée.
- Menus du collège publiés en photo dans Skolengo (illustration ou pièce jointe) : l'appli **lit la photo** et affiche le menu **en tableau jour par jour**, directement visible. La photo d'origine reste consultable sous le tableau. Si la lecture échoue, la photo s'affiche à la place.
- Correction : une fonction de date de la carte Menus portait le même nom qu'une autre de l'appli, ce qui pouvait casser l'affichage des menus.

## 3.31.2 — 07/12/2026

- Lecture des photos de menus : un échec n'est plus mémorisé, par exemple si le modèle de lecture n'était pas encore téléchargé. L'appli réessaie au passage suivant.

## 3.31.1 — 07/12/2026

- Appli de nouveau légère : la 3.31.0 pesait 48 Mo, à cause du modèle de lecture de texte intégré. Le modèle est maintenant fourni par les services Google du téléphone, qui le téléchargent une fois.

## 3.31.0 — 07/12/2026

- Menus du collège en **tableau directement visible**. Quand le menu n'est publié qu'en photo, l'appli **lit la photo sur le téléphone** (reconnaissance de texte ML Kit, hors ligne). Elle essaie la photo dans les 4 sens, retrouve les jours (lundi… vendredi) et range chaque plat sous son jour. Le résultat s'affiche en tableau, le menu le plus récent déplié, avec un bouton pour voir la photo d'origine.
- Chaque photo n'est lue qu'une fois, puis le résultat est gardé. Si la lecture échoue, la photo s'affiche comme avant.
- Le modèle de lecture est fourni par les services Google du téléphone : l'appli reste légère.

## 3.30.0 — 07/12/2026

- Menus de la cantine : nouvelle source, le **site public du collège**, à régler une fois dans la carte Menus › « Site du collège ». L'appli repère les actualités « Menu … » (les 4 plus récentes) et les vérifie toutes les 3 heures avec Skolengo.
- Quand l'actualité donne les plats en texte, l'appli en fait un **tableau simple, jour par jour**. Quand le menu est une photo, comme l'affiche du collège, elle **affiche la photo**. Touche la photo pour l'agrandir, zoomer et **la pivoter** (« ↻ Pivoter »), car les affiches sont souvent photographiées de côté. Un menu en PDF s'ouvre d'une touche.

## 3.29.1 — 07/12/2026

- Menus de l'école (ONE) : quand un billet de blog parle de menu (par exemple « MENU Novembre » du blog périscolaire), l'appli ouvre le billet complet. Elle affiche son titre, son texte et **la photo du menu**. Touche la photo pour l'ouvrir en grand, puis « ➕ Agrandir » pour zoomer et la parcourir.
- Les images des nouveautés de l'école s'affichent aussi dans l'onglet Nouveautés.
- Les images sont gardées en cache sur le téléphone pour s'afficher tout de suite la fois suivante.

## 3.29.0 — 06/12/2026

- Cahier de textes et devoirs : la matière s'affiche dans une **pastille de couleur pleine avec texte blanc**, et chaque devoir a un liseré de sa couleur sur la gauche. Le texte du devoir garde la couleur normale. C'est lisible sur tous les thèmes, clairs comme sombres.
- Page Cantine › **Menus de la cantine** : l'appli reprend les menus publiés par le collège dans ses actualités Skolengo, avec les pièces jointes (PDF du menu) à télécharger. Elle reprend aussi ceux de l'école dans ONE : mots du carnet de catégorie cantine, et billets du blog ou actualités qui parlent de menu. Le plus récent est déplié.

## 3.28.0 — 06/12/2026

- **Une couleur par matière** dans le cahier de textes de l'école et dans les devoirs du collège. Une matière garde toujours la même couleur (français, maths, anglais, histoire-géo, sciences… ont la leur), et chaque devoir est encadré de cette couleur.
- École › **Carnet** : les mots du carnet de liaison s'affichent dans l'appli. La liste montre l'enfant, l'enseignant, la catégorie, la date, et « à signer » ou « ✅ signé ». Un mot s'ouvre en entier avec son texte. Le bouton **« ✍️ Signer le mot »** demande une confirmation avant d'envoyer la signature. La pastille compte les mots à signer.
- Notification à chaque nouveau mot du carnet.
- Plus aucun renvoi vers ONE pour le carnet et le cahier de textes.

## 3.27.2 — 06/12/2026

- École › **Cahier de textes** : correction de la lecture. ONE range les jours du cahier dans une liste « data », que l'appli ne lisait pas, d'où le renvoi vers ONE. Format observé par l'intégration open source « ha-edifice ».
- Présentation plus lisible : un titre par jour (« Aujourd'hui », « Demain », puis la date), la matière en couleur, puis le travail à faire en gros caractères. Plus aucun renvoi vers ONE dans cet onglet.

## 3.27.1 — 06/12/2026

- École › **Cahier de textes** lu directement dans l'appli : séances jour par jour, « À venir » d'abord, puis les jours précédents. La pastille compte les séances des 7 prochains jours.
- Les boutons « Ouvrir » (carnet de liaison, cahier de textes, nouveautés) affichent la page ONE **dans l'appli**, déjà connectée, avec un bouton « ‹ Retour à l'appli ». Avant, ils ouvraient le navigateur.

## 3.27.0 — 06/12/2026

- Nouvelle tuile **🏫 École** pour l'ENT **ONE** de l'école primaire (le même compte que l'appli ONE Pocket). Elle a quatre onglets : **Nouveautés** (tout le fil de l'école), **Carnet** (mots du carnet de liaison), **Cahier de textes** et **Messages**. Chaque nouveauté peut s'ouvrir dans ONE.
- Messages ONE : lecture complète, pièces jointes, réponse à l'expéditeur après confirmation (même fenêtre que pour Skolengo).
- Notification à chaque nouveauté, avec une vérification toutes les heures.
- Réglages › **École (ONE)** : adresse de l'ENT (oneconnect.edifice.io par défaut), identifiant et mot de passe (gardé chiffré). Ne fonctionne pas avec les réseaux ONE qui passent par ÉduConnect.

## 3.26.0 — 06/12/2026

- Réglages › Application › **Revenir à une version précédente** : liste les anciennes versions avec leurs nouveautés et guide le retour en arrière, étape par étape. 1) Sauvegarder les réglages dans un fichier. 2) Télécharger l'ancienne version dans « Téléchargements ». 3) Désinstaller la version actuelle. 4) Installer le fichier, puis restaurer la sauvegarde. Android interdit d'installer une version plus ancienne par-dessus une plus récente, d'où la désinstallation.
- Sur Android 6 et 7, seules les versions à partir de la 3.22.0 sont proposées, puisque les précédentes demandent Android 8.

## 3.25.0 — 06/12/2026

- Messages : **répondre depuis l'appli**. Sous un message ouvert, une zone « Répondre » permet d'écrire puis d'envoyer, après confirmation. La réponse part dans Skolengo, à ton nom, et la conversation se recharge avec elle. La zone n'apparaît que si l'expéditeur autorise les réponses.
- Un message ouvert dans l'appli est aussi marqué lu dans Skolengo (c'est Skolengo qui le fait à l'ouverture). La liste et la pastille de l'appli se mettent à jour tout de suite.
- Correction : les jetons Skolengo rafraîchis pendant la lecture d'un message sont maintenant enregistrés, ce qui évite des reconnexions inutiles.

## 3.24.0 — 06/12/2026

- Collège › Vie scolaire : nouvelle carte **Observations et punitions**. Elle affiche le résumé (observations positives, à améliorer, punitions et punitions à faire), puis les punitions (motif, date, échéance, travail demandé) et les observations (positives ou à améliorer, avec le professeur).
- Notification à chaque nouvelle observation ou punition. La pastille de l'onglet compte celles des 7 derniers jours.

## 3.23.2 — 06/12/2026

- Messages du collège : l'appli demande maintenant explicitement le texte à Skolengo (comme pour les notes), puis le cherche aussi dans le résumé de la conversation et dans sa dernière réponse. Si aucun texte n'arrive, un « détail technique » liste les champs reçus, pour pouvoir corriger.

## 3.23.1 — 06/12/2026

- Messages : correction de l'affichage « null » à la place du texte de certains messages du collège. L'appli prend alors le texte brut du message, sinon le contenu enregistré dans la conversation. Si un message n'a vraiment aucun texte, elle l'indique et renvoie vers la pièce jointe.

## 3.23.0 — 06/12/2026

- Collège › Notes : les trimestres précédents sont consultables. Un bouton par trimestre, avec sa moyenne générale, affiche ses notes et ses moyennes par matière. Une ligne « Évolution » résume la progression d'un trimestre à l'autre.
- « Toutes les notes » affiche la liste complète de la période, et pas seulement les 8 dernières.
- Les trimestres passés sont relus au plus une fois par jour.

## 3.22.0 — 06/12/2026

- L'appli s'installe à partir d'**Android 6** (au lieu d'Android 8), par exemple sur une ancienne tablette Lenovo Yoga Tab 3. Avant Android 8 : les notifications et le réveil du covoiturage règlent eux-mêmes leur son et leur vibration, l'icône est ronde, et quelques effets visuels s'affichent plus simplement.
- Une vérification automatique bloque désormais toute nouvelle version qui utiliserait une fonction absente d'Android 6.

## 3.21.1 — 06/12/2026

- Notes Skolengo : nouvelle forme de requête qui précise les champs voulus. Sans cette précision, Skolengo répondait « 500 Resource error » pour certains collèges. Si une évaluation n'a pas de titre, son intitulé (par exemple « participation 2 ») s'affiche à la place.
- Vie scolaire : Skolengo plante si on demande toutes les absences d'un coup ; l'appli les demande maintenant type par type (absences, retards, départs anticipés, dispenses), puis les réunit.
- Solution trouvée grâce à l'intégration open source « ha-skolengo », qui avait rencontré les mêmes erreurs.

## 3.21.0 — 06/12/2026

- Apparence : deux nouveaux thèmes, **Moderne** (clair, bleu nuit, cartes plates) et **Moderne sombre**, à choisir dans Réglages › Apparence de l'appli. Les thèmes actuels restent disponibles et Menthe reste le thème par défaut.
- APK administrateur reconnaissable au premier coup d'œil : couleurs ardoise et ambre, bandeau « 🛡️ Mode administrateur » sur toutes les pages, tuile « Administration » sur l'accueil, nom « Gestion enfants — Admin » et icône à bouclier ambre.
- Collège › Messages : touche un message pour le lire en entier (tous les échanges de la conversation). Les pièces jointes se téléchargent dans « Téléchargements ».

## 3.20.2 — 06/12/2026

- Vie scolaire : correction de l'erreur 500 de Skolengo. L'appli demandait 30 absences d'un coup alors que Skolengo en accepte 20 au maximum ; elle réessaie aussi sous d'autres formes. Même limite de 20 appliquée aux notes (3.20.1).

## 3.20.1 — 06/12/2026

- Notes : quand Skolengo répond « erreur 500 », l'appli réessaie autrement : autres formes de requête, pages de 20 notes, puis période précédente si la période en cours ne répond pas. Le nom de la période affichée (trimestre) apparaît à côté du titre « Notes ».
- Message plus clair si le collège ne publie pas les notes dans Skolengo (« Notes indisponibles » au lieu de « Notes non lues »).

## 3.20.0 — 06/12/2026

- Accueil : la tuile « Emploi du temps » devient **🎒 Collège**. Son sous-titre résume ce qui est nouveau (cours annulés, devoirs, messages non lus…).
- Page **Collège** réorganisée en onglets : **Cours** (emploi du temps du jour et cours annulés), **Devoirs** (tous les devoirs à venir, jour par jour), **Notes** (moyenne générale et dernières notes), **Vie scolaire** et **Messages**, avec une pastille pour ce qui est nouveau, et l'état de Skolengo en bas de page.
- La ligne « 🎒 Cours » du résumé du jour de l'accueil reste inchangée.

## 3.19.1 — 06/12/2026

- Skolengo, notes : **moyenne générale** de la période en cours, en tête de la carte « Dernières notes », calculée à partir des moyennes de chaque matière et de leurs coefficients, avec le détail par matière.

## 3.19.0 — 05/12/2026

- Skolengo, **notes** : notification à chaque nouvelle note (avec la moyenne de la matière), et dernières notes dans la page 🎒.
- Skolengo, **absences et retards** : alerte quand la vie scolaire note l'enfant absent ou en retard, et liste des 30 derniers jours dans la page 🎒.
- Cantine, **jours habituels** : les jours cochés dans « Réserver ou annuler en lot » sont retenus, et **⭐ Préparer le mois prochain** sélectionne toutes les réservations du mois suivant (tu vérifies, puis Valider).
- Covoiturage, **équité** : tableau « Trajets ce mois-ci » par personne, et suggestion de la personne la moins sollicitée sur chaque jour libre.
- **Sauvegarde automatique** chaque semaine sur le Synology (Réglages › Sécurité et sauvegarde), avec ton mot de passe gardé chiffré sur le téléphone.
- **🩺 État de l'appli** (en haut des Réglages) : notifications, heure exacte des réveils, économie de batterie, covoiturage, portail cantine, mail du bus, Skolengo, planning et sauvegarde, avec un bouton pour corriger chaque point.

## 3.18.0 — 05/12/2026

- Skolengo, **emploi du temps réel** : la page 🎒 affiche les vrais cours des 14 prochains jours (salle, professeur, annulations), sans saisie. Le résumé de l'accueil l'utilise aussi.
- Skolengo, **sortie plus tôt** : notification quand le dernier cours d'un jour est annulé. La page Covoiturage propose « Mettre 15h05 » (c'est toi qui confirmes). Les fins de journée réelles sont partagées avec tous les téléphones du covoiturage (heure de sortie, réveils, widget).
- Skolengo, **devoirs** : sous les cours du jour où ils sont à rendre, rappel le soir (à partir de 18 h) pour le lendemain, et nombre de devoirs dans le résumé du jour.
- Skolengo, **messages du collège** : notification des nouveaux messages, et derniers messages en bas de la page 🎒.
- Covoiturage, **rappel du soir** (vers 19 h) : à celui qui va chercher les enfants le lendemain, ou alerte s'il n'y a personne.
- **Résumé de la semaine** le dimanche soir : cantine, bus et covoiturage de la semaine à venir. Les deux notifications se désactivent dans Réglages › Covoiturage.
- Aide et README à jour (administration, import de profil, nouveautés).

## 3.17.0 — 05/12/2026

- Fichier de profil : il contient aussi l'**adresse du portail cantine** et l'**établissement Skolengo** (sans aucun identifiant). À l'import, le portail est réglé, et Réglages › Skolengo propose directement « Se connecter à <collège> » : la personne n'a plus qu'à se connecter avec son propre compte.
- Administration : « Réglages communs » (ex-« Réglages du covoiturage ») avec le portail cantine (prérempli) et la recherche de l'établissement Skolengo.

## 3.16.3 — 05/12/2026

- Administration, dépannage : on peut taper le **prénom** (ex. « Util1 ») au lieu du nom de compte (« covoitutil1 »). Nouveau bouton 🛠️ à côté de chaque personne de la liste, qui lance directement la vérification de son compte.

## 3.16.2 — 05/12/2026

- Administration, « Ajouter une personne » : champ facultatif pour **choisir son mot de passe NAS** (vide = créé automatiquement). Le compte et le mot de passe NAS sont rappelés « pour info » dans le résultat, après un ajout ou un nouveau fichier.

## 3.16.1 — 05/12/2026

- Administration : les **Réglages du covoiturage** passent juste sous la connexion, avant « Ajouter une personne », puisqu'ils sont nécessaires d'abord. Leur titre indique « ✅ complets » ou « ⚠️ à remplir ».
- Code de partage : saisie facilitée (majuscules et tirets automatiques), retenu après la première saisie.

## 3.16.0 — 05/12/2026

- Administration entièrement simplifiée, en une page :
  - **Connexion au NAS** une fois (gardée 15 minutes) ;
  - **Ajouter une personne** : on tape son prénom, l'appli fait tout (compte, groupe, droits normaux et avancés, WebDAV seul, test d'écriture) puis enregistre son fichier de profil et affiche le mot de passe du fichier à lui donner ;
  - **Personnes du covoiturage** : liste, avec « 📦 Nouveau fichier » (nouveau mot de passe et nouveau profil) et 🗑️ pour retirer quelqu'un ;
  - **Réglages du covoiturage** (adresse WebDAV, code de partage, dossier, groupe) saisis une fois, enregistrés chiffrés ;
  - **Dépannage d'un compte** (vérifier / corriger), replié par défaut.

## 3.15.1 — 05/12/2026

- Administration : la connexion administrateur reste ouverte **15 minutes après la dernière action**. Il n'est plus nécessaire de ressaisir le mot de passe (ni le code 2 étapes) avant chaque étape. Elle est gardée en mémoire seulement, jamais enregistrée. Un bandeau « 🔓 Connecté au NAS » s'affiche à l'étape 1, avec un bouton **Se déconnecter**.

## 3.15.0 — 05/12/2026

- Administration, étape 5c : **comptes du covoiturage**. La carte liste les comptes du groupe du covoiturage. Pour chacun :
  - **🔑 Nouveau mot de passe** : mot de passe proposé et modifiable, test WebDAV avec le nouveau mot de passe, puis bouton « Préparer le fichier de profil » qui remplit l'étape 5b ;
  - **🗑️ Supprimer** : suppression du compte, après confirmation.
- Les comptes administrateurs et les comptes hors du groupe ne sont jamais modifiés.

## 3.14.1 — 05/12/2026

- Administration, étape 5b : l'adresse WebDAV et le dossier se saisissent directement dans la carte du fichier de profil (préremplis avec ce qui est déjà connu). Intitulés plus clairs : « Prénom affiché dans le covoiturage », « Compte Synology (identifiant) ».

## 3.14.0 — 05/12/2026

- Administration, étape 5b : **fichier de profil**. Fabrique un fichier chiffré (adresse WebDAV, compte, mot de passe, dossier, code de partage du covoiturage) à envoyer à la personne, avec un mot de passe de fichier à lui donner à part. Rempli automatiquement après une création à l'étape 4.
- Toutes les versions : retour de **Réglages › Sécurité et sauvegarde › Importer un profil**. L'import règle le covoiturage du téléphone d'un coup (même identité dans le covoiturage si elle était déjà réglée) sans toucher au reste des réglages.
- Étape 4 : le code de partage apparaît dans les identifiants à recopier.

## 3.13.0 — 05/12/2026

- Administration, étape 5a : limiter un compte au **seul WebDAV**. Les autres applications (DSM, File Station, Photos…) lui sont refusées. La case est cochée par défaut à la création d'un compte (étape 4), et disponible en option pour « Corriger les droits » (étape 3). Le test WebDAV final confirme que le covoiturage marche toujours.
- Le message « Touche Corriger les droits » n'apparaît plus pendant une correction ou une création, puisque l'appli corrige déjà elle-même.

## 3.12.0 — 05/12/2026

- Administration, étape 4 : **Créer un compte** en un geste. L'appli crée le compte sur le NAS avec un mot de passe solide (modifiable), le met dans le groupe du covoiturage et règle ses droits (permissions normales et avancées). Elle teste ensuite la connexion WebDAV et l'écriture avec ce compte, puis affiche les identifiants à recopier, avec un bouton Copier.
- Le nom du compte est proposé à partir du prénom (ex. « covoitzoe »).

## 3.11.0 — 05/12/2026

- Administration, étape 2 : la vérification lit aussi les **autorisations de partage avancées** du dossier (la cause du blocage de covoitclaire) et calcule les droits réels en tenant compte des deux couches.
- Administration, étape 3 : nouveau bouton **🔧 Corriger les droits**. Il met le compte dans le groupe du covoiturage, donne la Lecture/Écriture au groupe (permissions normales et, si elles sont activées, avancées), puis revérifie et refait le test WebDAV si le mot de passe est saisi.
- Les permissions sont envoyées comme le fait le Panneau de configuration de DSM (requête groupée), seule méthode acceptée par DSM.

## 3.10.2 — 05/12/2026

- Administration, étape 2 : le test WebDAV essaie aussi d'ouvrir directement le dossier du covoiturage (même s'il n'apparaît pas dans la liste), puis d'y écrire, et indique quoi faire si le serveur WebDAV garde d'anciens droits en mémoire.

## 3.10.1 — 05/12/2026

- Administration, étape 2 : quand le test WebDAV ne peut pas se faire (adresse ou mot de passe manquant), l'appli le dit au lieu de l'ignorer en silence.

## 3.10.0 — 04/12/2026

- Administration, étape 2 : « Vérifier les droits » d'un compte, sans rien modifier. L'appli affiche ses groupes, le nom exact du dossier partagé et ses droits réels sur chaque dossier (réglés sur le compte, venant de ses groupes, et le résultat).
- En option : test de la connexion WebDAV avec le compte lui-même (dossiers qu'il voit), et test d'écriture avec un petit fichier créé puis supprimé aussitôt.
- Le mot de passe administrateur reste dans le champ tant que tu es sur la page Administration (il n'est jamais enregistré).

## 3.9.0 — 04/12/2026

- Retour de la version administrateur (GestionEnfants-admin.apk), reprise étape par étape. Étape 1 : page Administration avec un simple **test de connexion administrateur au NAS**. Le test affiche le détail de chaque étape (DSM trouvé, connexion sécurisée, droits administrateur, modèle et version de DSM) et ne modifie rien sur le NAS.

## 3.8.0 — 04/12/2026

- Suppression de la partie administration des membres : plus de version « admin » (GestionEnfants-admin.apk), plus de page Administration, de création de comptes sur le Synology ni d'import de profil. Il reste deux versions : avec et sans planning.
- Le diagnostic du covoiturage (dossiers réellement visibles par le compte) est conservé.

## 3.7.5 — 03/12/2026

- Covoiturage : quand le Synology refuse l'enregistrement, l'appli demande au Synology quels dossiers le compte voit réellement et explique la cause exacte : dossier invisible (droits réels « Pas d'accès », souvent à cause d'un groupe comme « users »), dossier en lecture seule, ou nom différent (majuscules).

## 3.7.4 — 03/12/2026

- Administration : à la création d'un compte, l'appli donne aussi directement au compte la Lecture/Écriture sur le dossier partagé du covoiturage, en plus du groupe. Le compte fonctionne même si le groupe n'a pas les bons droits.
- Nouveau bouton « 🔧 Redonner l'accès au dossier » pour un compte déjà créé (corrige l'erreur « le Synology refuse l'enregistrement »).
- Message clair si le dossier partagé indiqué dans le profil n'existe pas sur le Synology.

## 3.7.3 — 03/12/2026

- Administration : message clair quand le nom de compte existe déjà sur le Synology ou qu'il est réservé (code 3107), avec un nom proposé ; autres refus de DSM expliqués (nombre maximum de comptes, espace disque, autre administrateur en cours de modification).

## 3.7.2 — 03/12/2026

- Administration : correction de l'erreur « pas le droit de créer des utilisateurs » (code 105) avec DSM 7.2 et plus récent. DSM exige désormais une connexion sécurisée supplémentaire (poignée de main chiffrée « Noise ») pour donner tous les droits à la session ; l'appli la fait maintenant, comme l'interface web de DSM.
- Si DSM demande de reconfirmer le mot de passe administrateur, l'appli le fait automatiquement.
- Nouveau bouton « J'ai créé ce compte à la main dans DSM » : en dernier recours, les identifiants sont repris dans le profil comme après une création automatique.

## 3.7.1 — 03/12/2026

- Administration : correction de l'erreur « le Synology a répondu 401 » à la création d'un compte. L'appli vérifie maintenant que l'adresse est bien celle de DSM ; si c'est le serveur WebDAV du covoiturage qui répond (port 5005/5006), elle retrouve DSM toute seule sur le port 5001, sinon elle explique quelle adresse indiquer.
- Compatibilité avec les anciennes versions de DSM (chemin de connexion détecté automatiquement).

## 3.7.0 — 03/12/2026
- Nouveau : prévenir quand un professeur est absent (Skolengo).
  - Réglages › 🧑‍🏫 Skolengo : chercher l'établissement, puis se connecter avec son compte parent sur la page de l'établissement. Le mot de passe n'est jamais lu par l'appli.
  - Toutes les 30 minutes environ, l'appli lit l'emploi du temps des 14 prochains jours. Elle envoie une notification pour chaque cours barré (annulé), avec la matière, le jour, l'heure et le professeur.
  - Page Emploi du temps : liste des cours annulés à venir, cours barrés dans le jour concerné, et heure de fin réelle des cours (à confirmer avec le collège).
  - Résumé du jour de l'accueil : « ⚠️ N annulé(s) » sur la ligne Cours.
- Aide et README mis à jour.

## 3.6.1 — 01/12/2026
- Administration › Créer le compte : une adresse de DSM en http:// (comme dans le navigateur, port 5000) est acceptée. L'appli passe automatiquement en https:// sur le port 5001, pour que le mot de passe administrateur ne circule jamais en clair.
- L'adresse de DSM n'est plus préremplie avec l'adresse extérieure du covoiturage, seulement avec une adresse du réseau local.
- Message d'erreur plus utile quand le Synology ne répond pas : l'appli dit s'il répond en HTTP mais pas en HTTPS, ou s'il faut utiliser son adresse IP locale.

## 3.6.0 — 01/12/2026
- Administration : « 🔐 Créer son compte sur le Synology » crée pour chaque utilisateur son propre compte DSM, ajouté au groupe du covoiturage, avec un mot de passe fort généré. Ce compte n'a accès qu'au dossier du covoiturage, et ses identifiants sont repris automatiquement dans le profil.
  - Connexion administrateur à DSM en HTTPS, avec la validation en 2 étapes si elle est activée. Le mot de passe administrateur n'est jamais enregistré, et l'appli se déconnecte de DSM après chaque opération.
  - Bouton « Vérifier » : contrôle la connexion et l'existence du groupe.
  - « 🗑️ Supprimer son compte du Synology » retire l'accès d'un utilisateur. C'est aussi proposé quand on supprime l'utilisateur de la liste.
  - Les réglages à faire une seule fois dans DSM (groupe « covoiturage », permissions, WebDAV) sont expliqués dans l'appli.

## 3.5.3 — 01/12/2026
- Administration : le mail pour les réponses du bus ne fait plus partie des profils. Chaque utilisateur saisit sa propre adresse dans son appli, où l'expéditeur de la compagnie est déjà prérempli.
- Après l'import d'un profil, l'appli rappelle les deux choses à saisir soi-même : les identifiants du portail cantine et l'adresse mail.

## 3.5.2 — 01/12/2026
- Administration : dans le formulaire d'un utilisateur, le champ « Expéditeur des réponses du bus » est déjà rempli (tad-charleville@pretapartir.fr) et repris dans le fichier de profil.

## 3.5.1 — 01/12/2026
- Administration : les identifiants du portail cantine ne font plus partie des profils. Ils sont propres à chaque utilisateur, qui les saisit dans son appli. Seule l'adresse du portail est reprise.
- Après l'import d'un profil, l'appli rappelle de saisir ses identifiants du portail cantine.

## 3.5.0 — 01/12/2026
- Nouvelle version « Gestion enfants (admin) » (GestionEnfants-admin.apk), avec une page 🛠️ Administration :
  - créer et modifier les utilisateurs, avec leurs accès : Synology du covoiturage, mail, portail cantine, planning, prénoms des enfants, trajet ;
  - préremplir avec ses propres réglages ;
  - générer pour chacun un fichier de profil chiffré, protégé par un mot de passe à lui donner à part.
- Toutes les versions : Réglages › Sécurité et sauvegarde › « 📥 Importer un profil » remplit d'un coup les réglages fournis par l'administrateur. Les certificats déjà acceptés par l'administrateur sont repris.
- Aide et README mis à jour.

## 3.4.1 — 01/12/2026
- Aide : l'import de l'emploi du temps depuis un fichier est expliqué.
- Documentation GitHub (README) entièrement réécrite pour l'appli actuelle : les deux versions, l'installation, le premier réglage, toutes les fonctions et les notes techniques.

## 3.4.0 — 01/12/2026
- Covoiturage : bouton « 🚌 Rentre en bus » sur chaque jour, quand Léa rentre en bus sans réservation. Le jour passe en « personne à aller chercher », sans réveil, et tout le monde est prévenu. « Il faut y aller finalement » annule.
- 👥 Personnes du covoiturage : chaque membre peut maintenant être modifié (prénom, initiales, photo), y compris ceux qui ont l'appli, et retiré si besoin. Pour soi-même, « Modifier » ouvre ses réglages du covoiturage.

## 3.3.0 — 01/12/2026
- Covoiturage : deux réveils pour chacun de mes jours, par défaut 30 minutes puis 10 minutes avant la sortie du collège. Chacun s'active à part.
- Puissance au choix pour chaque réveil :
  - 🔉 Doux : une sonnerie de notification ;
  - 🔊 Normal : sonnerie d'alarme répétée, en plein écran ;
  - 📢 Fort : pareil, avec le volume d'alarme poussé au maximum, puis remis comme avant.
- Un bouton « Tester » pour chaque réveil.

## 3.2.0 — 01/12/2026
- Covoiturage : réveil avant d'aller chercher les enfants. Pour chacun de mes jours, le téléphone sonne 30 minutes avant l'heure de sortie (durée réglable : 15, 20, 30 ou 45 minutes, ou 1 heure). Le réveil s'affiche en plein écran, même verrouillé, avec un bouton « Arrêter ».
  - Les réveils se recalculent tout seuls quand un jour est pris, échangé ou annulé, quand l'heure change, et après un redémarrage du téléphone.
  - Réglages › Covoiturage › ⏰ Réveil, avec un bouton pour tester.

## 3.1.1 — 24/11/2026
- Emploi du temps : bouton « 📂 Importer un fichier texte (.txt) » pour charger un emploi du temps gardé sur le téléphone. La semaine A/B est déduite de la ligne de référence du fichier. L'emploi du temps n'a donc jamais besoin d'être dans l'appli publiée.

## 3.1.0 — 24/11/2026
- Nouveau : « 🎒 Emploi du temps » de l'enfant (tuile sur l'accueil). Les cours s'affichent jour par jour, avec semaines A et B, récréations, pause déjeuner et heure de sortie. Il se saisit en texte, une ligne par cours.
- Résumé du jour de l'accueil : ligne « 🎒 Cours » avec l'heure de début et de fin des cours.
- Aide : partie « Emploi du temps ».

## 3.0.0 — 24/11/2026
- Vacances scolaires mises à jour automatiquement chaque semaine depuis l'open data de l'Éducation nationale (zone B, académie de Reims), avec repli sur les dates intégrées. Les jours fériés (Pâques, Ascension, Pentecôte…) sont calculés pour toutes les années.
- Cantine : « 📅 Réserver ou annuler en lot » sélectionne d'un coup les jours de la semaine cochés du mois affiché, puis on valide.
- Cantine : bouton « 🍴 Voir les menus de la cantine » quand le portail publie une page de menus. Elle s'ouvre dans l'appli, déjà connectée.
- Covoiturage : « 🔁 Échanger » propose d'échanger un de ses jours contre celui d'une autre personne, qui accepte ou refuse d'une touche. Tout le monde est prévenu.
- Nouvelle catégorie « 🔒 Sécurité et sauvegarde » dans les Réglages :
  - verrouillage de l'appli par empreinte, visage ou code du téléphone ;
  - sauvegarde chiffrée de tous les réglages, sur le Synology ou dans un fichier, et restauration sur un nouveau téléphone.
- Aide mise à jour pour toutes ces nouveautés. La ligne « Lien avec mon planning » n'apparaît plus comme réglée à tort.

## 2.9.0 — 24/11/2026
- Réglages réorganisés : chaque catégorie (Couleurs, Bus, Portail cantine, Planning, Covoiturage, Widget, Application) apparaît sur une seule ligne, avec son icône et un court résumé. Son contenu s'ouvre d'une touche, et une seule catégorie est ouverte à la fois.
- Bus : les trois sous-parties (Enfant et trajet, Mon identité, Réponses de la compagnie) s'ouvrent elles aussi d'une touche.
- Les liens « modifier » ailleurs dans l'appli (identité, covoiturage, planning, aide) ouvrent directement la bonne catégorie.

## 2.8.2 — 24/11/2026
- Dès la première installation, l'adresse du portail famille et l'expéditeur des réponses de bus (tad-charleville@pretapartir.fr) sont déjà remplis dans les Réglages. Il n'y a rien à saisir.

## 2.8.1 — 24/11/2026
- Aide : nouvelle partie « 📧 Boîtes mail compatibles », avec un tableau des fournisseurs reconnus (Free, Orange, SFR, Bouygues, La Poste, Gmail, Yahoo, iCloud, GMX, Infomaniak) et le type de mot de passe à utiliser. Elle explique aussi comment faire avec un autre fournisseur, et indique que les boîtes Microsoft ne sont pas compatibles.
- Réglages › Bus › Réponses de la compagnie : lien « Quelles boîtes mail sont compatibles ? ». Une alerte s'affiche si on saisit une adresse Outlook, Hotmail, Live ou MSN.

## 2.8.0 — 24/11/2026
- Nouvelle page « ❓ Aide », accessible en haut des Réglages :
  - « ✅ Ta configuration » montre ce qui est déjà réglé et ce qu'il reste à faire ; une touche sur une ligne ouvre le bon réglage ;
  - un guide pas à pas, en parties dépliables : démarrage, demande de bus, réponses par mail, cantine, covoiturage, lien avec le planning, widget, mises à jour, problèmes fréquents.

## 2.7.3 — 24/11/2026
- Accueil : le résumé du jour est uniquement informatif, plus rien n'y est cliquable.
- Ligne Bus du résumé : seuls les jours où le bus est confirmé (✅) sont affichés, parmi les 3 prochains jours de classe. Sinon : « Aucun bus confirmé ces 3 prochains jours ».

## 2.7.2 — 24/11/2026
- Accueil : tuiles Cantine et Bus sans la petite icône. La grande icône de fond est entière et adaptée à la taille de la tuile, et le texte est placé en bas.

## 2.7.1 — 24/11/2026
- Accueil : les tuiles Cantine et Bus affichent leur icône en grand, en fond.
- Le nom de la ligne s'écrit « Ligne 14 » au lieu de « LIGNE14 » (tuile Bus, résumé, en-tête, listes). La tuile Bus affiche seulement la ligne.

## 2.7.0 — 24/11/2026
- Covoiturage : nouveau bouton « 🏫 Pas d'école » sur chaque jour (grève, journée pédagogique, sortie…). Le jour s'affiche alors « 🏫 Pas d'école : personne à aller chercher », sans covoiturage, et tous les téléphones sont prévenus. « Il y a école finalement » annule.
- Accueil, ligne Retour : affiche la raison quand personne n'a à aller chercher les enfants (🏫 Pas d'école, 🚌 Bus…), au lieu de « — ».

## 2.6.7 — 24/11/2026
- Bus › ⭐ Mes trajets favoris :
  - quand il n'y a aucun favori, l'appli explique que le trajet habituel (Réglages) remplit déjà la ligne et les arrêts, et qu'un favori retient en plus l'horaire ;
  - dès qu'un trajet complet est rempli et n'est pas encore en favori, un encadré propose « ★ L'enregistrer en favori », juste sous la liste ;
  - le favori qui correspond au trajet rempli est mis en évidence.
- « Forcer un jour » est replié par défaut pour alléger le haut de la page.

## 2.6.6 — 23/11/2026
- Accueil : mêmes couleurs translucides que dans les réglages. Cantine en bleu, Bus en vert et Covoiturage en rose, sur les lignes du résumé du jour comme sur les grandes tuiles.

## 2.6.5 — 23/11/2026
- Réglages : chaque catégorie a sa couleur, en translucide (lisible en thème clair comme en Ardoise) : Bus vert, Portail cantine bleu, Planning orange, Covoiturage rose, Widget turquoise, Couleurs violet, Application gris.

## 2.6.4 — 23/11/2026
- Réglages › Bus : un seul bloc bien visible (bandeau bleu, cadre), avec ses trois parties numérotées à l'intérieur : 1 · Enfant et trajet, 2 · Mon identité, 3 · Réponses de la compagnie.

## 2.6.3 — 23/11/2026
- Réglages réorganisés :
  - une seule partie « 🚌 Bus » regroupe l'enfant et le trajet habituel, mon identité pour les demandes, et les réponses de la compagnie (mail) ;
  - l'adresse du portail famille est maintenant dans « 🍽️ Portail cantine » ;
  - les prénoms des enfants du covoiturage sont dans « 🚗 Covoiturage ».

## 2.6.2 — 23/11/2026
- Réglages › Trajet de bus habituel : la ligne et les arrêts enregistrés sont de nouveau affichés dans les listes quand on revient dans les réglages (avant, elles revenaient à « Choisir la ligne… »).
- Bus › « ★ Enregistrer ce trajet » : le nom du favori se saisit dans une fenêtre aux couleurs du thème, et un message confirme l'enregistrement.

## 2.6.1 — 23/11/2026
- Cantine : correction de l'erreur « Impossible de joindre le portail » alors qu'internet fonctionne. Un texte du portail contenant certains caractères (par exemple une apostrophe écrite « \' ») bloquait la lecture de toute la page. Chaque valeur est maintenant lue séparément.
- Si la page du portail ne peut pas être lue, le message le dit clairement, avec le détail, au lieu de parler de connexion internet.

## 2.6.0 — 09/11/2026
- Covoiturage : nouvel encadré « 👥 Personnes du covoiturage ». On peut y ajouter quelqu'un qui n'a pas l'appli (grand-parent, voisin…), avec un nom, des initiales et une photo facultative, puis le modifier ou le retirer.
- Sur chaque jour, le bouton « 👤 Quelqu'un d'autre » (ou « Autre ») permet de choisir qui récupère les enfants : une personne de la liste, ou une nouvelle personne à ajouter tout de suite.
- Tous les téléphones sont prévenus (« Mamie récupère … (indiqué par Papa) »). Les initiales de ces personnes apparaissent aussi sur le widget.

## 2.5.3 — 04/11/2026
- Messages de l'appli : petite fenêtre aux couleurs du thème, avec une icône (✓ réussi, ⚠️ problème), au lieu de « La page file:// indique ».
- « Enregistré sur le téléphone. » après l'enregistrement des réglages.
- Questions (OK / Annuler) et saisies : fenêtres sans le titre « La page file:// indique ».

## 2.5.2 — 04/11/2026
- Sous-pages des réglages (covoiturage, lien avec le planning, affichage d'un code) : bouton « ‹ Retour » en haut, qui reste visible quand on fait défiler.
- Personnaliser le widget et Connexion au portail famille : bouton « ‹ Retour » en haut.
- La touche retour du téléphone ferme d'abord la sous-page ouverte, au lieu de quitter les réglages.

## 2.5.1 — 04/11/2026
- Réglages : grand bouton « ‹ Retour à l'accueil » en bas de la page.
- Le bouton « ‹ » en haut ramène toujours à l'accueil, même quand l'appli a été ouverte directement sur une page.

## 2.5.0 — 04/11/2026
- Covoiturage : nouvel encadré « 🎒 Heures de sortie (emploi du temps) ». On y saisit l'heure de fin des cours de chaque jour, en semaine A et en semaine B. L'heure de sortie de chaque jour est alors calculée automatiquement, et partagée avec tout le covoiturage.
- Vacances scolaires (zone B, 2026-2027) et jours fériés : affichés « 🏖️ … : pas d'école », sans covoiturage. Ces jours sont aussi ignorés par le widget et par l'indisponibilité automatique. On peut quand même ajouter un de ces jours en touchant son heure.
- Une heure mise à la main sur un jour précis reste prioritaire.

## 2.4.0 — 04/11/2026
- Accueil : la ligne Bus affiche les 3 prochains jours de classe, chacun avec son statut (✅ pris en compte, ⏳ en attente, ❌ refusé ou pas de demande) et l'horaire.

## 2.3.1 — 04/11/2026
- Accueil : le mercredi, la ligne Cantine affiche « Pas de cantine Mercredi » au lieu de « Pas encore vu ».

## 2.3.0 — 04/11/2026
- Covoiturage : quand le bus de Léa est validé (✅) pour un jour, ce jour passe en « 🚌 Léa prend le bus : personne à aller chercher » et on ne peut plus le prendre en covoiturage. C'est partagé avec tous les téléphones du covoiturage (ils sont prévenus).
- Si le bus est ensuite refusé ou retiré, le jour redevient à prendre (« il faut aller chercher… »).
- La synchronisation se fait à l'ouverture de l'appli, à l'ouverture du covoiturage et dès qu'une réponse de bus est indiquée à la main.

## 2.2.0 — 04/11/2026
- Bus : nouvel encadré « ⏳ Suivi des réservations », toujours visible.
- « Forcer un jour » : sur n'importe quelle date, marquer le bus comme ✅ pris en compte, ❌ refusé, ou 🗑️ le retirer (horaire facultatif). Utile pour une réservation faite par téléphone ou sur le site, ou pour corriger un jour.
- Une demande en attente pour ce jour-là est réglée en même temps ; l'accueil et le widget sont mis à jour.

## 2.1.0 — 04/11/2026

**Bus**
- Carte « Demandes en attente » en haut de la partie Bus : chaque demande sans réponse peut être marquée
  « ✅ Prise en compte » ou « ❌ Refusée » à la main, si le mail de la compagnie n'est pas arrivé ou pas reconnu.
  L'accueil et le widget sont mis à jour, et l'appli n'attend plus de mail pour cette demande.

## 2.0.0 — 04/11/2026

Première version numérotée : elle regroupe tout le travail fait jusqu'ici.

**Cantine**
- Calendrier du mois : toucher un jour pour réserver ou annuler, puis « Valider ».
- Connexion automatique au portail famille (identifiants chiffrés sur le téléphone).
- Suivi des demandes en attente : acceptée ✅ / refusée ❌, avec notification et mise à jour du widget.
- Conseils d'après le planning de travail (version « avec planning »), services à ignorer.

**Bus**
- Demande de transport simplifiée, trajet habituel choisi dans les réglages.
- Réponses de la compagnie lues dans la boîte mail : « prise en compte » ou « refusée ».

**Covoiturage**
- Fichier partagé chiffré sur un serveur WebDAV (Synology…), notifications des changements.
- Indisponibilité déduite du planning, photo de profil de chacun, initiales dans le widget.

**Appli**
- Accueil « Aujourd'hui », 5 thèmes de couleurs, widget réglable, mises à jour automatiques.
- Aucune donnée personnelle dans le code : prénoms, trajet et identifiants restent sur le téléphone.
