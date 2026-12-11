package dev.neptune.lighting;

import java.util.Comparator;
import java.util.HashMap;
import java.util.PriorityQueue;

/** Bounded reverse light propagation for static generation queries, independent of engine chunk state. */
public final class ReferenceSkyLight {
    @FunctionalInterface public interface Opacity { int at(int x, int y, int z); }
    @FunctionalInterface public interface SkyCeiling { int at(int x, int z); }
    private record Position(int x, int y, int z) { }
    private record Visit(Position position, int cost) { }
    private static final int[][] OFFSETS = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};
    private ReferenceSkyLight() { }

    public static int sample(int x, int y, int z, int minimumY, int maximumYExclusive, Opacity opacity, SkyCeiling ceiling) {
        if (y >= maximumYExclusive) { return 15; }
        if (y < minimumY) { return 0; }
        var start = new Position(x, y, z);
        var distances = new HashMap<Position, Integer>();
        var pending = new PriorityQueue<Visit>(Comparator.comparingInt(Visit::cost));
        distances.put(start, 0);
        pending.add(new Visit(start, 0));
        while (!pending.isEmpty()) {
            var visit = pending.remove();
            var position = visit.position();
            if (visit.cost() != distances.get(position)) { continue; }
            if (position.y() == maximumYExclusive) { return 15 - visit.cost(); }
            if (position.y() >= ceiling.at(position.x(), position.z())) { return 15 - visit.cost(); }
            int cost = visit.cost() + Math.max(1, Math.min(15, opacity.at(position.x(), position.y(), position.z())));
            if (cost >= 15) { continue; }
            for (var offset : OFFSETS) {
                var neighbor = new Position(position.x() + offset[0], position.y() + offset[1], position.z() + offset[2]);
                if (neighbor.y() < minimumY || neighbor.y() > maximumYExclusive || cost >= distances.getOrDefault(neighbor, 15)) { continue; }
                distances.put(neighbor, cost);
                pending.add(new Visit(neighbor, cost));
            }
        }
        return 0;
    }
}
