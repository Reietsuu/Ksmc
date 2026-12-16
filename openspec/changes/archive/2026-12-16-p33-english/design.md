# Design

1. **Langue par défaut** : celle du navigateur ou du système ; anglais si ce n'est pas le français. Une machine réglée en `C.UTF-8`
   (serveurs, CI) passe donc de français à anglais : `KSMC_LANG=fr` rétablit l'ancien comportement. Les sorties `json`, `yaml` et `name`
   ne changent pas.
2. **Pages des modules** : le dashboard transmet `api.lang` et remonte la page quand la langue change. Un module qui l'ignore reste tel quel.
3. **CLI** : les annotations restent en français dans le code, `en.json` les traduit par un `ResourceBundle` picocli par commande. Des tests
   refusent un texte d'aide ou un en-tête sans traduction. Les messages avec variables donnent les deux textes sur place (`Lang.tr`).
4. **Hors sujet** : messages d'erreur du controller, descriptions de commandes fournies par un module, messages en jeu (déjà modifiables
   dans la configuration des modules) et documentation restent en français.
