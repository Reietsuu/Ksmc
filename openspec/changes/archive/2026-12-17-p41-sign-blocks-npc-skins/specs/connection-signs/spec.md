## ADDED Requirements

### Requirement: Bloc coloré selon la situation
Quand `blocks` donne une couleur à la situation d'un panneau, le bloc qui le porte SHALL prendre cette couleur en gardant sa matière, s'il est
déjà teint. Tout autre bloc SHALL rester inchangé.

#### Scenario: Service ouvert
- **WHEN** un panneau posé sur de la laine blanche montre un service ouvert et que `blocks.online` vaut `lime`
- **THEN** la laine devient vert clair et le panneau reste en place

#### Scenario: Décor
- **WHEN** le panneau est posé sur de la pierre
- **THEN** la pierre ne change pas

### Requirement: Skin des PNJ
Un PNJ `mannequin` SHALL pouvoir prendre l'apparence d'un joueur désigné par son pseudo, sur les serveurs qui le permettent. Le skin SHALL être
refusé pour un autre type de PNJ.

#### Scenario: Création avec un skin
- **WHEN** un administrateur crée un PNJ `mannequin` avec le pseudo `Notch`
- **THEN** les serveurs de la task montrent un mannequin qui porte ce profil
