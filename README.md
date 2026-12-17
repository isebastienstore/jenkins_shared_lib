# CT2S Jenkins shared library

La bibliothèque est chargée dans Jenkins sous le nom `my-shared-library`.

## Compatibilité

Les fonctions historiques (`gitCheckout`, `mvnBuild`, `dockerBuild`, `dockerImagePush`, `dockerImageScan`, `dockerDeploy`, etc.) restent inchangées pour les autres applications, notamment Digital CT2S.

Les nouvelles fonctions préfixées `lims` sont réservées au pipeline LIMS. Leur ajout ne modifie aucun appel historique. Aucun de ces appels ne provisionne une infrastructure ni ne déploie une application.

## Fonctions LIMS

| Fonction            | Paramètres                                                                 | Comportement                                                                                                                                                   |
| ------------------- | -------------------------------------------------------------------------- | -------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `limsMavenBuild`    | `skipFrontendTests`, `skipIntegrationTests` : booléens, `false` par défaut | Build Maven `prod`, tests unitaires Java actifs ; lint séparé si les tests Angular sont désactivés.                                                            |
| `limsDockerBuild`   | `imageUri`, `tags`, `revision`, `buildNumber`                              | Construit l'image et tous les tags fournis ; ajoute les labels de traçabilité.                                                                                 |
| `limsPublishEcr`    | `imageUri`, `tags`, identifiants de credentials facultatifs                | Publie les tags dans ECR avec le credential helper et un répertoire Docker temporaire nettoyé en sortie.                                                       |
| `limsDockerCleanup` | `imageUri`, `tags`                                                         | Supprime uniquement les tags locaux du build, sans toucher aux volumes ni aux autres images.                                                                   |
| `limsTrivyScan`     | `image`, `scannerImage`, `severity` facultatif                             | Scanne l'image exacte avec un conteneur Trivy ; bloque sur `HIGH,CRITICAL` par défaut et archive le rapport JSON, y compris en cas d'échec.                    |
| `limsSonarAnalysis` | `installationName`, `credentialsId`, `skipFrontendTests`                   | Analyse Maven avec la version du scanner déjà déclarée dans LIMS ; conserve les artefacts et gère les rapports Jest absents lorsque les tests sont désactivés. |
| `limsQualityGate`   | `timeoutMinutes` facultatif (10 par défaut), `webhookSecretId` facultatif  | Attend le résultat SonarQube et arrête le pipeline si le contrôle qualité est refusé.                                                                          |

`imageUri` désigne le dépôt sans tag. `tags` doit être une liste explicite, par exemple le commit, le numéro du build et `latest`. Le scan accepte seulement une référence versionnée ou un digest ; `latest` est refusé. `scannerImage` doit également contenir une version validée ou un digest : aucune version Trivy n'est choisie implicitement.

Trivy reçoit une image exportée avec `docker image save`. Le conteneur s'exécute avec l'UID/GID de l'agent et ne reçoit pas le socket Docker. Le rapport est archivé sous `target/security/trivy-image.json` ; la commande reste en échec si le scan échoue ou trouve une vulnérabilité bloquante. Les seuils doivent être définis à partir du premier inventaire, sans masquer les résultats.

## Prérequis Jenkins

- Agent Linux avec Java compatible avec LIMS, Docker et les wrappers Maven/npm du projet.
- Publication ECR : `docker-credential-ecr-login`, credentials Jenkins `AWS_ACCESS_KEY` et `AWS_SECRET_KEY` (secret text), ou autres IDs via `accessKeyCredentialsId` et `secretKeyCredentialsId`.
- SonarQube : extension Jenkins SonarQube Scanner, installation nommée, token de projet stocké dans Jenkins et webhook vers `<URL_JENKINS>/sonarqube-webhook/`.
- Trivy : image Docker versionnée accessible depuis l'agent et accès réseau aux bases de vulnérabilités.

L'installation Docker de SonarQube et la préparation de Terraform sont des opérations séparées, sur le serveur choisi. Les secrets, les fichiers d'état Terraform et les données applicatives ne doivent pas être enregistrés dans cette bibliothèque.

## Exemple dans le Jenkinsfile LIMS

```groovy
@Library('my-shared-library@main') _

// À l'intérieur des steps du pipeline :
limsMavenBuild(skipFrontendTests: true, skipIntegrationTests: true)

def imageUri = "${env.IMAGE_REGISTRY}/${params.ECR_REPOSITORY}"
def tags = [env.GIT_SHA, "build-${env.BUILD_NUMBER}", 'latest']
limsDockerBuild(imageUri: imageUri, tags: tags, revision: env.GIT_SHA, buildNumber: env.BUILD_NUMBER)

// À activer après installation et configuration des outils :
// limsSonarAnalysis(installationName: 'sonarqube-lims', credentialsId: 'sonar-lims-token', skipFrontendTests: true)
// limsQualityGate(webhookSecretId: 'sonar-lims-webhook')
// limsTrivyScan(image: "${imageUri}:${env.GIT_SHA}", scannerImage: '<image Trivy avec version ou digest validé>')

limsPublishEcr(imageUri: imageUri, tags: tags)
```

Dans le pipeline réel, placer SonarQube et son contrôle qualité après le build Maven, puis Trivy après la construction de l'image et avant la publication ECR.

## Vérification locale

Avec Groovy 2.4.21 disponible sous forme de JAR :

```shell
java -cp "$GROOVY_JAR:src" groovy.ui.GroovyMain test/limsStepsTest.groovy
git diff --check
```

Les tests vérifient les options Maven, les tags Docker, les credentials ECR, la propagation des erreurs Trivy, l'archivage des rapports, les contrôles Sonar et la syntaxe shell générée. Ils n'exécutent aucun build Docker, aucune analyse Sonar réelle et aucune publication ECR. La compatibilité avec Jenkins et ses extensions doit ensuite être vérifiée par une exécution réelle du pipeline LIMS.
