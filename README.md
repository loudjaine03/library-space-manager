# EspaceLib : système de réservation des salles d'une médiathèque

EspaceLib permet aux membres d'une médiathèque universitaire (étudiants, enseignants, personnel)
de réserver ses espaces en ligne. Chaque salle a ses **privilèges** (qui a le droit de la réserver),
la salle informatique en libre-service se réserve **poste par poste**, et la salle de lecture et la
bibliothèque, en accès libre, affichent leur **affluence en direct** grâce à des capteurs de comptage.
Un administrateur gère les salles, consulte toutes les réservations, les statistiques et le journal d'audit.

| Espace | Mode | Places | Qui peut réserver ? |
|---|---|---|---|
| Salle de conférence | salle entière | 80 | enseignants et personnel |
| Salle multimédia | salle entière | 12 | enseignants et personnel |
| Salles informatiques TP 1 et TP 2 | salle entière | 20 chacune | enseignants et personnel |
| Salle informatique en libre-service | **un poste** | 16 postes | tous (étudiants, enseignants, personnel) |
| Salles de réunion A et B | salle entière | 12 et 6 | tous (réunions de clubs, associations…) |
| Salle de lecture, bibliothèque | **accès libre**, sans réservation | 60 et 40 | affluence mesurée par capteurs |

Architecture **client-serveur** :

```
 Navigateur ──WebSocket──► Application cliente (Java) ──CORBA/IIOP──► Serveur de réservation (Java) ──► MongoDB
                              ▲                                            │
                              └──────── rappels CORBA (mises à jour) ──────┤
 Capteurs de comptage (simulés) ──CORBA reportOccupancy (signé HMAC)──────────┘
```

| Notion demandée | Où la trouver |
|---|---|
| **CORBA** | `idl/EspaceLib.idl` (interfaces `BookingService`, `BookingListener` et `SensorService`), `server/BookingServiceImpl`, `server/SensorServiceImpl`, `client/ServerConnection`, `client/BookingListenerImpl`, `sensor/SensorSimulator` |
| **MongoDB** | `server/store/MongoStore` : collections `users`, `rooms`, `bookings`, `occupancy`, `audit_log`, index unique par créneau et par poste |
| **Multithreading** | pool de threads de l'ORB, verrous par salle/jour et par utilisateur (`server/BookingManager`), threads `notify`, `audit`, `maintenance`, un thread par capteur, test de concurrence (`client/StressTester`) |
| **Sécurité de la base** | `common/crypto/*`, `server/FieldCrypto`, `server/AuthService` : AES-256-GCM, Argon2id, clés hors de la base, mot de passe chiffré pour le serveur, rôles et privilèges par salle, capteurs authentifiés (HMAC-SHA256 + anti-rejeu), validation, journal d'audit |

Le rapport complet est dans **`Rapport_EspaceLib.docx`**.

---

## 1. Prérequis

| Outil | Vérification |
|---|---|
| Java 17 (JDK) | `java -version` |
| Maven 3.8+ | `mvn -v` |
| Node.js 18+ (pour construire l'interface) | `node -v` |
| MongoDB 6 ou 7 + MongoDB Compass | `mongosh --eval "db.runCommand({ping:1})"` doit afficher `{ ok: 1 }` |

## 2. Construction (une seule fois)

Dans le dossier du projet :

| Windows | macOS / Linux |
|---|---|
| `.\scripts\build.bat` | `scripts/build.sh` |

À la fin : `BUILD SUCCESS`, avec les 15 tests réussis, et le fichier `backend/target/espacelib.jar`.

## 3. Démonstration sur un seul ordinateur (1 serveur + capteurs + 2 clients)

**Windows :** `.\scripts\demo.bat`

Ou à la main, dans quatre terminaux (le serveur d'abord) :

```
.\scripts\run-server.bat
.\scripts\run-sensors.bat
.\scripts\run-client.bat 7001 8001
.\scripts\run-client.bat 7002 8002
```

Au **premier lancement**, le serveur demande deux mots de passe (8 caractères minimum, lettres et chiffres) :
1. le **mot de passe maître**, qui protège les clés de chiffrement (`data/server/keystore.json`) ;
2. le mot de passe du compte **`admin`**.

Le mot de passe maître est redemandé à chaque démarrage du serveur.

Ouvrez ensuite http://127.0.0.1:8001 (client 1) et http://127.0.0.1:8002 (client 2).

Idées de démonstration :
- créez un compte **étudiant** et un compte **enseignant** : l'étudiant voit le cadenas 🔒 sur la salle de
  conférence et les salles de TP, l'enseignant peut les réserver ;
- réservez un **poste** dans la salle en libre-service : le créneau affiche « 15/16 postes libres » sur l'autre client ;
- ouvrez l'onglet **Affluence en direct** : les compteurs bougent toutes les 3 secondes ;
- en tant qu'`admin`, onglet *Test de concurrence* : 50 threads, 1 seule réservation acceptée.

Les capteurs simulent une affluence qui dépend de l'heure (presque vide le soir). Pour une
démonstration le soir : `.\scripts\run-sensors.bat --hour 13` (simule 13 h).

## 4. Deux ordinateurs (même réseau Wi-Fi)

Sur l'ordinateur **serveur** (IP obtenue avec `ipconfig`, par ex. 192.168.1.10) :
```
.\scripts\run-server.bat --host 192.168.1.10
```
Sur l'ordinateur **client** :
```
.\scripts\run-client.bat 7001 8001 --server http://192.168.1.10:8090
```
Autorisez Java dans le pare-feu Windows (réseaux privés). Ports utilisés par le serveur : TCP 9000 (CORBA) et 8090 (adresse IOR).

Les capteurs peuvent aussi tourner sur un autre ordinateur : copiez-y le fichier `data\server\sensors.key`
(clé secrète des capteurs) puis lancez
`.\scripts\run-sensors.bat --server http://192.168.1.10:8090 --key-file sensors.key`.

## 5. Tests

```
cd backend
mvn test
```
- `SecurityTest` : AES-256-GCM, chiffrement des champs, Argon2id, mot de passe chiffré, coffre de clés, validation.
- `BookingSystemIT` : vrai serveur et vrai client CORBA. Il vérifie les conflits de réservation, **50 requêtes
  simultanées pour la même salle et pour le même poste (1 seule acceptée)**, la réservation de postes,
  les capteurs (signature, rejeu, horodatage), les privilèges et les règles, les rappels CORBA,
  le blocage après 5 échecs et le refus d'un mot de passe rejoué.

Total : **15 tests** (6 + 9).

## 6. Options utiles

| Serveur | Défaut |
|---|---|
| `--host <ip>` | 127.0.0.1 |
| `--corba-port <n>` / `--http-port <n>` | 9000 / 8090 |
| `--mongo-uri <uri>` / `--mongo-db <nom>` | `mongodb://127.0.0.1:27017` / `espacelib` |
| `--storage memory` | sans MongoDB (rien n'est sauvegardé) |

| Client | Défaut |
|---|---|
| `--server <url>` | `http://127.0.0.1:8090` |
| `--host <ip>` | IP de cet ordinateur, que le serveur utilise pour les mises à jour en direct |

| Capteurs | Défaut |
|---|---|
| `--server <url>` | `http://127.0.0.1:8090` |
| `--key-file <fichier>` | `data/server/sensors.key` |
| `--zones <id:capacité,…>` | `lecture:60,bibliotheque:40` |
| `--period-ms <n>` | 3000 |
| `--hour <h>` | heure réelle (simule une heure de la journée) |

## 7. Structure du projet

```
idl/EspaceLib.idl               contrat CORBA
backend/src/main/java/
  EspaceIDL/                       stubs et squelettes générés depuis l'IDL
  com/espacelib/
    Main.java                      point d'entrée (server | client | sensor)
    common/   crypto (AES-GCM, Argon2id, X25519, coffre de clés), corba (ORB), util
    server/   BookingServer, BookingServiceImpl, BookingManager, AuthService,
              SessionManager, FieldCrypto, Notifier, AuditService, MaintenanceService,
              SensorServiceImpl, OccupancyService
    server/store/  MongoStore, InMemoryStore
    client/   ClientApp, ServerConnection, BookingListenerImpl, WsGateway, StressTester
    sensor/   SensorSimulator (capteurs de comptage simulés)
backend/src/test/java/             SecurityTest, BookingSystemIT
frontend/                          interface React + TypeScript (en français)
scripts/                           build, run-server, run-sensors, run-client, demo
docs/                              captures d'écran et schéma
```

## 8. Problèmes fréquents

| Message | Solution |
|---|---|
| `Is MongoDB running?` | Démarrez MongoDB (ou lancez avec `--storage memory`) |
| `Wrong master password` | Mot de passe maître incorrect. Pour repartir de zéro : supprimez `data\server` et la base `espacelib` |
| La page affiche « Connexion au serveur de réservation… » | Le serveur n'est pas lancé, ou mauvaise adresse `--server` |
| Pas de mise à jour en direct sur un autre ordinateur | Lancez le client avec `--host <son IP>` et autorisez Java dans le pare-feu |
| « en attente du capteur… » dans Affluence en direct | Lancez `run-sensors` **après** le serveur |
| `Signature du capteur invalide` | Le capteur n'a pas la bonne clé : recopiez `data/server/sensors.key` |
| `Address already in use` | Un autre programme utilise ce port : fermez les anciennes fenêtres |
