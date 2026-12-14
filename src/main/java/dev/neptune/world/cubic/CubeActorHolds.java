package dev.neptune.world.cubic;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.World;

import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/** Scoped simulation holds; network dispatch, world ticks and cube workers continue independently. */
public final class CubeActorHolds {
    private record Actor(World world, UUID id) { }
    public record Metrics(long worldTicks, long playerTicks, long clientTicks, long moves) { }
    public static final class Hold {
        private long session, token;
        private final Thread owner = Thread.currentThread();
        private final AtomicLong worldTicks = new AtomicLong(), playerTicks = new AtomicLong(), clientTicks = new AtomicLong(), moves = new AtomicLong();
        private Hold(long session, long token) { this.session = session; this.token = token; }
        public Metrics metrics() { return new Metrics(worldTicks.get(), playerTicks.get(), clientTicks.get(), moves.get()); }
        private boolean matches(long session, long token) { return this.session == session && this.token == token; }
        private void requireOwner() { if (Thread.currentThread() != owner) { throw new IllegalStateException("Actor hold belongs to its world owner thread"); } }
    }
    private static final ConcurrentHashMap<Actor, Hold> holds = new ConcurrentHashMap<>();
    private CubeActorHolds() { }
    public static void initialize() {
        ServerLifecycleEvents.SERVER_STOPPING.register(CubeActorHolds::clearServer);
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> holds.entrySet().removeIf(entry ->
            !entry.getKey().world().isClient() && entry.getKey().world().getServer() == server && entry.getKey().id().equals(handler.player.getUuid())));
    }
    public static Hold begin(PlayerEntity actor, long session, long token) {
        if (!actor.getEntityWorld().getRegistryKey().equals(World.OVERWORLD) || session < 1 || token < 1) { throw new IllegalArgumentException("Invalid cubic actor hold"); }
        if (!actor.getEntityWorld().isClient() && !actor.getEntityWorld().getServer().isOnThread()) { throw new IllegalStateException("Server actor hold belongs to its server owner"); }
        var key = new Actor(actor.getEntityWorld(), actor.getUuid()); var next = new Hold(session, token);
        var previous = holds.putIfAbsent(key, next);
        if (previous == null) { return next; }
        previous.requireOwner();
        if (!previous.matches(session, token)) { throw new IllegalStateException("Actor already belongs to another pending transition"); }
        return previous;
    }
    public static boolean held(Entity actor) { return actor instanceof PlayerEntity && holds.containsKey(new Actor(actor.getEntityWorld(), actor.getUuid())); }
    public static Hold replaceSameWorldActor(PlayerEntity previous, PlayerEntity replacement, long session, long token) {
        if (previous.getEntityWorld() != replacement.getEntityWorld() || !previous.getUuid().equals(replacement.getUuid())
            || !replacement.getEntityWorld().getRegistryKey().equals(World.OVERWORLD) || session < 1 || token < 1) {
            throw new IllegalArgumentException("Replacement hold requires the same Overworld and actor identity");
        }
        if (!replacement.getEntityWorld().isClient() && !replacement.getEntityWorld().getServer().isOnThread()) { throw new IllegalStateException("Replacement hold belongs to the server owner"); }
        var key = new Actor(replacement.getEntityWorld(), replacement.getUuid()); var current = holds.get(key);
        if (current != null) { current.requireOwner(); }
        var next = new Hold(session, token); holds.put(key, next); return next;
    }
    public static Hold adopt(PlayerEntity actor, long previousSession, long previousToken, long session, long token) {
        if (session < 1 || token < 1) { throw new IllegalArgumentException("Invalid adopted actor hold"); }
        var current = holds.get(new Actor(actor.getEntityWorld(), actor.getUuid()));
        if (current == null || !current.matches(previousSession, previousToken)) { throw new IllegalStateException("Bootstrap actor hold differs from its admission"); }
        current.requireOwner(); current.session = session; current.token = token; return current;
    }
    public static boolean matches(PlayerEntity actor, long session, long token) {
        var current = holds.get(new Actor(actor.getEntityWorld(), actor.getUuid()));
        return current != null && current.matches(session, token);
    }
    public static void release(PlayerEntity actor, long session, long token) {
        var key = new Actor(actor.getEntityWorld(), actor.getUuid()); var current = holds.get(key);
        if (current == null || !current.matches(session, token)) { throw new IllegalStateException("Actor hold release differs from its transition"); }
        current.requireOwner(); holds.remove(key, current);
    }
    public static boolean skip(Entity actor, int path) {
        if (!(actor instanceof PlayerEntity)) { return false; }
        var current = holds.get(new Actor(actor.getEntityWorld(), actor.getUuid()));
        if (current == null) { return false; }
        switch (path) {
            case 0 -> current.worldTicks.incrementAndGet();
            case 1 -> current.playerTicks.incrementAndGet();
            case 2 -> current.clientTicks.incrementAndGet();
            case 3 -> current.moves.incrementAndGet();
            default -> throw new IllegalArgumentException("Unknown actor simulation path");
        }
        return true;
    }
    public static void clearClientWorldsExcept(World current) {
        holds.entrySet().removeIf(entry -> entry.getKey().world().isClient() && entry.getKey().world() != current);
    }
    public static void clearServerActor(MinecraftServer server, UUID actor) {
        if (!server.isOnThread()) { throw new IllegalStateException("Actor cleanup belongs to its server owner"); }
        holds.entrySet().removeIf(entry -> !entry.getKey().world().isClient() && entry.getKey().world().getServer() == server && entry.getKey().id().equals(actor));
    }
    private static void clearServer(MinecraftServer server) {
        holds.entrySet().removeIf(entry -> !entry.getKey().world().isClient() && entry.getKey().world().getServer() == server);
    }
}
