# Design

1. **Purpur** a sa propre API : petit résolveur dédié. `latest` suit la version annoncée comme courante, pas la plus récente de la liste.
2. **Pufferfish** publie sur Jenkins, un job par ligne de Minecraft, avec la version dans le nom du fichier : `lines`, `{line}` et
   `artifactPattern` étendent `jenkins` sans code propre au projet. Seule la dernière version de chaque ligne existe.
3. **Définition déjà créée par l'utilisateur** sous le même nom : le chart la laisse en place (sinon la mise à jour échouerait).
4. **Bedrock utilise NetherNet** (depuis Bedrock 26.60) : annonce en TCP, puis jeu en UDP. Kubernetes répartit ces deux connexions
   séparément : avec plusieurs proxies, elles n'arriveraient pas au même. La CRD impose donc `maxServiceCount: 1` ; les joueurs Java gardent
   leur propre task de proxies, dans le même réseau.
5. **Adresse publique** : le Pod ne la connaît pas. Elle vient de `advertiseAddresses`, sinon du load balancer, sinon de la détection de Geyser.
6. **Réglages par options JVM** de Geyser, prioritaires sur son fichier : un template peut régler tout le reste.
7. **Versions** : derniers Geyser et Floodgate, vérifiés par SHA-256 ; un template qui contient le même fichier le remplace.
