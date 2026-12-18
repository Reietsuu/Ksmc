package io.ksmc.wire.manifest;

import java.util.ArrayList;
import java.util.List;

/** Demande de sauvegarde envoyée au wrapper : {@code ksmc:backup <JSON>} sur le sujet des commandes du service. */
public class BackupRequest {
    /** Commande de contrôle, jamais transmise à la console du serveur. */
    public static final String COMMAND = "ksmc:backup ";
    /** Suspend les écritures du serveur (save-off, save-all flush) pour un snapshot ; reprise seule après N secondes. */
    public static final String FREEZE = "ksmc:freeze ";
    /** Répond « ok » quand les écritures sont suspendues et terminées, une erreur avant. */
    public static final String FREEZE_READY = "ksmc:freeze-ready";
    public static final String THAW = "ksmc:thaw";
    /** Identifiant : date UTC, suivie de {@code -manual} pour une sauvegarde demandée par un utilisateur. */
    public static final String ID_PATTERN = "\\d{8}-\\d{6}(-manual)?";

    public String id;
    /** Motifs glob exclus de l'archive. */
    public List<String> excludes = new ArrayList<String>();
}
