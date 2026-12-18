# Design

## Decisions

1. **SpongeVanilla seulement** par défaut : SpongeForge demande Forge, déjà construit par un Job ; le paramètre `artifact` permet d'essayer un autre artefact.
2. **Versions** : version = Minecraft, build = version de l'artefact. `latest` = dernière build recommandée. Une version de Minecraft
   sans build recommandée prend la plus récente (souvent une RC).
3. **JAR** : `universal` (se lance seul) ; les anciennes versions (1.12.2) n'ont que le JAR principal. L'API donne un SHA-1, pas de SHA-256 :
   pas de somme vérifiée, comme pour Purpur.
4. **Forwarding** : Sponge lit du HOCON, où une clé écrite plus bas l'emporte. Le wrapper ajoute ses lignes à la fin de
   `config/sponge/sponge.conf` (API 8+, Minecraft 1.16+ : `ip-forwarding.mode = MODERN|LEGACY`), après une marque qui lui permet
   de les remplacer au démarrage suivant. Avant 1.16 : `global.conf`, legacy seulement (le mode moderne n'existait pas).
   Réglages lus dans le code de Sponge (`IpForwardingCategory`, `ModuleCategory`).
5. **Pas de bridge Sponge** dans ce change : le service fonctionne, son état vient du ping du wrapper (comme sans bridge).
