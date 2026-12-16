## ADDED Requirements

### Requirement: Langue de la CLI
La CLI SHALL afficher son aide, ses tableaux et ses messages en français ou en anglais, selon `KSMC_LANG` (`fr` ou `en`), sinon selon la
langue du système, avec l'anglais par défaut. Les sorties `json`, `yaml` et `name` SHALL NOT dépendre de la langue.

#### Scenario: Système en anglais
- **WHEN** `ksmc --help` est lancé sur un système réglé en anglais
- **THEN** toute l'aide des commandes de Ksmc est en anglais
