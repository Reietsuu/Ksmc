# Design

1. **Copie, pas remplacement.** L'archive est d'abord enregistrée sur le volume ; la copie suit. Un stockage distant lent ou en panne ne
   fait échouer aucune sauvegarde, et la restauration habituelle reste locale.
2. **Comparer les deux listes** plutôt que tenir une file d'envois : ce qui manque à distance est copié, le plus récent d'abord. Les
   sauvegardes déjà présentes à l'activation et celles manquées pendant une panne sont donc rattrapées, même après un redémarrage.
3. **Une absence locale ne supprime jamais une copie** : c'est justement le cas où elle sert. Seules une suppression demandée et la
   rotation (`keep`) suppriment, des deux côtés.
4. **Client S3 écrit avec le JDK** (signature v4, envoi en parties de 16 Mio) : le SDK AWS ajouterait des dizaines de bibliothèques pour
   six requêtes. Adresses `endpoint/bucket/clé`, acceptées par AWS et les services compatibles. Testé contre `versitygw`, qui vérifie les
   signatures, et avec l'exemple de signature publié par AWS.
5. **Clés d'accès dans un Secret existant**, lu par le controller seul. Elles ne passent ni par les valeurs du chart ni par les Pods de jeu.

## Limites
- Seules les sauvegardes de services sont copiées ; templates et données des modules (permissions, sanctions) restent sur le volume.
- Les archives ne sont pas chiffrées par Ksmc : utiliser le chiffrement du bucket.
- Un controller tué pendant un gros envoi laisse des parties incomplètes : prévoir une règle de nettoyage sur le bucket.
