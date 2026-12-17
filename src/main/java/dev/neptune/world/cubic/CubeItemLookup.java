package dev.neptune.world.cubic;

import net.minecraft.entity.Entity;
import net.minecraft.entity.ItemEntity;
import net.minecraft.util.TypeFilter;
import net.minecraft.util.function.LazyIterationConsumer;
import net.minecraft.util.math.Box;
import net.minecraft.world.entity.EntityLookup;
import java.util.*;
import java.util.function.*;
import java.util.stream.StreamSupport;

/** Spatial queries include independently visible items even when native column sections are hidden. */
final class CubeItemLookup implements EntityLookup<Entity> {
    private final EntityLookup<Entity> nativeLookup;
    private final Supplier<List<ItemEntity>> items;
    private final Predicate<Entity> visible;
    CubeItemLookup(EntityLookup<Entity> nativeLookup, Supplier<List<ItemEntity>> items, Predicate<Entity> visible) {
        this.nativeLookup = nativeLookup; this.items = items; this.visible = visible;
    }
    @Override public Entity get(int id) { var value = nativeLookup.get(id); return value != null && visible.test(value) ? value : null; }
    @Override public Entity get(UUID id) { var value = nativeLookup.get(id); return value != null && visible.test(value) ? value : null; }
    @Override public Iterable<Entity> iterate() { return () -> StreamSupport.stream(nativeLookup.iterate().spliterator(), false).filter(visible).iterator(); }
    @Override public <U extends Entity> void forEach(TypeFilter<Entity, U> filter, LazyIterationConsumer<U> consumer) {
        nativeLookup.forEach(filter, value -> visible.test(value) ? consumer.accept(value) : LazyIterationConsumer.NextIteration.CONTINUE);
    }
    @Override public void forEachIntersects(Box box, Consumer<Entity> consumer) {
        var seen = new HashSet<UUID>();
        nativeLookup.forEachIntersects(box, value -> { if (visible.test(value) && seen.add(value.getUuid())) { consumer.accept(value); } });
        for (var item : items.get()) { if (item.getBoundingBox().intersects(box) && seen.add(item.getUuid())) { consumer.accept(item); } }
    }
    @Override public <U extends Entity> void forEachIntersects(TypeFilter<Entity, U> filter, Box box, LazyIterationConsumer<U> consumer) {
        var seen = new HashSet<UUID>(); var stopped = new boolean[1];
        nativeLookup.forEachIntersects(filter, box, value -> {
            if (stopped[0]) { return LazyIterationConsumer.NextIteration.ABORT; }
            if (!visible.test(value) || !seen.add(value.getUuid())) { return LazyIterationConsumer.NextIteration.CONTINUE; }
            var result = consumer.accept(value); stopped[0] = result.shouldAbort(); return result;
        });
        if (stopped[0]) { return; }
        for (var item : items.get()) {
            var typed = filter.downcast(item);
            if (typed != null && item.getBoundingBox().intersects(box) && seen.add(item.getUuid()) && consumer.accept(typed).shouldAbort()) { return; }
        }
    }
}
