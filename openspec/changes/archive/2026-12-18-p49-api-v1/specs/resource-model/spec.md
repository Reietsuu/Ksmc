## MODIFIED Requirements

### Requirement: Groupe d'API et types de ressources
Le système SHALL enregistrer le groupe d'API `ksmc.io` en version `v1`, version stockée, avec les types namespacés `ServiceTask`,
`ServiceGroup`, `ServiceTemplate`, `CloudService`, `SoftwareDefinition` et `KsmcModule`. La version `v1alpha1` SHALL rester servie avec
le même schéma, marquée dépréciée.

#### Scenario: CRDs installées
- **WHEN** l'opérateur exécute `kubectl api-resources --api-group=ksmc.io` après installation
- **THEN** les six types sont listés comme namespacés avec les noms courts `mctask`, `mcgroup`, `mctpl`, `mcsvc`, `mcsw` et `mcmod`

#### Scenario: Ancienne version
- **WHEN** un manifeste en `ksmc.io/v1alpha1` est appliqué, ou existait avant la mise à jour
- **THEN** il est accepté avec un avertissement de dépréciation et se lit en `ksmc.io/v1`
