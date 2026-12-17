package io.ksmc.bridge;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/** Plateforme simulée enregistrant les appels du bridge. */
final class FakePlatform implements Platform {
    final Map<String, String> servers = new ConcurrentHashMap<>();
    final List<String> calls = new CopyOnWriteArrayList<>();
    final List<String> logs = new CopyOnWriteArrayList<>();
    /** Thread principal simulé (par défaut : exécution sur place). */
    java.util.concurrent.Executor main = Runnable::run;
    final List<OnlinePlayer> players = new CopyOnWriteArrayList<>();

    public String name() {
        return "fake";
    }

    public void log(String message) {
        logs.add(message);
    }

    public void registerServer(String name, String host, int port) {
        servers.put(name, host + ":" + port);
    }

    public void unregisterServer(String name) {
        servers.remove(name);
    }

    public List<OnlinePlayer> onlinePlayers() {
        return new ArrayList<>(players);
    }

    public boolean sendPlayer(String player, String server) {
        calls.add("send " + player + " " + server);
        return true;
    }

    public boolean kickPlayer(String player, String reason) {
        calls.add("kick " + player + " " + reason);
        return player.equals("Steve");
    }

    public boolean messagePlayer(String player, String message) {
        calls.add("message " + player + " " + message);
        return true;
    }

    public boolean titlePlayer(String player, String title, String subtitle) {
        calls.add("title " + player + " " + title + "/" + subtitle);
        return true;
    }

    @Override
    public void tablistText(String player, String header, String footer) {
        calls.add("tab " + player + " " + header + "|" + footer);
    }

    @Override
    public void tablistNames(String viewer, Map<String, NetworkTablist.Entry> names, boolean sorted) {
        names = names == null ? null : new java.util.TreeMap<>(names);
        StringBuilder b = new StringBuilder("names " + viewer);
        if (names != null) {
            names.forEach((uuid, e) -> b.append(' ').append(uuid).append('=').append(e.name).append('@').append(e.order));
        }
        calls.add(b.toString());
    }

    @Override
    public void sidebar(String player, String title, List<String> lines) {
        calls.add("sidebar " + player + " " + title + lines);
    }

    @Override
    public void tablistOthers(String viewer, List<NetworkTablist.Other> others, boolean sorted) {
        StringBuilder b = new StringBuilder("others " + viewer);
        others.forEach(o -> b.append(' ').append(o.player).append('=').append(o.entry.name).append('@').append(o.entry.order));
        calls.add(b.toString());
    }

    @Override
    public boolean hasPermission(String player, String permission) {
        return player.startsWith("staff");
    }

    @Override
    public int ping(String player) {
        return 42;
    }

    public int maxPlayers() {
        return 20;
    }

    public String motd() {
        return "A Minecraft Server";
    }

    public Double tps() {
        return 19.9;
    }

    @Override
    public void moduleCommands(List<String> names, boolean enabled) {
        calls.add("commands " + names.get(0) + " " + enabled);
    }

    @Override
    public java.util.concurrent.Executor mainThread() {
        return main;
    }
}
