package dev.neptune.client;

import dev.neptune.NeptuneMod;
import dev.neptune.config.ClientMemoryBudget;
import dev.neptune.config.ClientMemorySettings;
import net.minecraft.client.MinecraftClient;
import net.minecraft.text.Text;

/** Temporary, announced session budget; it does not write the player's options file. */
public final class ClientMemoryGuard {
    private final ClientMemorySettings settings;
    private boolean prepared, active;
    private int originalRender, originalSimulation, appliedRender, appliedSimulation;
    private int ticks, pressureTicks, lastReduction;

    public ClientMemoryGuard(ClientMemorySettings settings) { this.settings = settings; }

    public void prepare(MinecraftClient client) {
        if (prepared || !settings.enabled()) { return; }
        originalRender = client.options.getViewDistance().getValue();
        originalSimulation = client.options.getSimulationDistance().getValue();
        prepared = true; active = false; ticks = 0; pressureTicks = 0; lastReduction = -200;
        apply(client, false);
    }

    public void joined(MinecraftClient client) {
        boolean neptune = client.world != null && client.world.getDimensionEntry().getKey()
            .map(key -> key.getValue().toString().equals("neptune:overworld")).orElse(false);
        if (!neptune) { restore(client); return; }
        boolean preparedOnJoin = !prepared;
        if (preparedOnJoin) { prepare(client); }
        active = prepared;
        if (active && preparedOnJoin && client.getNetworkHandler() != null
            && (originalRender != appliedRender || originalSimulation != appliedSimulation)) { client.options.sendClientSettings(); }
        if (active && (originalRender != appliedRender || originalSimulation != appliedSimulation)) {
            message(client, "Neptune memory budget: " + Runtime.getRuntime().maxMemory() / 1048576L + " MiB heap; render "
                + originalRender + " → " + appliedRender + ", simulation " + originalSimulation + " → " + appliedSimulation
                + ". Previous distances return when you leave this world.");
        }
    }

    private void apply(MinecraftClient client, boolean synchronize) {
        int previousRender = client.options.getViewDistance().getValue(), previousSimulation = client.options.getSimulationDistance().getValue();
        var plan = ClientMemoryBudget.plan(Runtime.getRuntime().maxMemory(), client.options.getViewDistance().getValue(),
            client.options.getSimulationDistance().getValue(), settings);
        appliedRender = plan.renderDistance(); appliedSimulation = plan.simulationDistance();
        client.options.getViewDistance().setValue(appliedRender);
        client.options.getSimulationDistance().setValue(appliedSimulation);
        if (synchronize && client.getNetworkHandler() != null
            && (previousRender != appliedRender || previousSimulation != appliedSimulation)) { client.options.sendClientSettings(); }
    }

    public void tick(MinecraftClient client) {
        if (!active || client.world == null) { return; }
        ticks++;
        int requestedRender = client.options.getViewDistance().getValue(), requestedSimulation = client.options.getSimulationDistance().getValue();
        var plan = ClientMemoryBudget.plan(Runtime.getRuntime().maxMemory(), requestedRender, requestedSimulation, settings);
        if (requestedRender > plan.renderDistance() || requestedSimulation > plan.simulationDistance()) {
            apply(client, true); message(client, "Neptune kept distances within the current heap budget: render " + appliedRender + ", simulation " + appliedSimulation + ".");
        }
        long used = Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory();
        pressureTicks = used * 100 / Runtime.getRuntime().maxMemory() >= settings.pressurePercent() ? pressureTicks + 1 : 0;
        if (pressureTicks >= 40 && ticks - lastReduction >= 200 && client.options.getViewDistance().getValue() > 3) {
            appliedRender = Math.max(3, client.options.getViewDistance().getValue() - 2);
            appliedSimulation = 5;
            client.options.getViewDistance().setValue(appliedRender);
            client.options.getSimulationDistance().setValue(appliedSimulation);
            client.options.sendClientSettings();
            lastReduction = ticks; pressureTicks = 0;
            message(client, "Neptune reduced distances under heap pressure: render " + appliedRender + ", simulation " + appliedSimulation + ".");
        }
    }

    public void restore(MinecraftClient client) {
        if (!prepared) { return; }
        if (client.options.getViewDistance().getValue() == appliedRender) { client.options.getViewDistance().setValue(originalRender); }
        if (client.options.getSimulationDistance().getValue() == appliedSimulation) { client.options.getSimulationDistance().setValue(originalSimulation); }
        prepared = false; active = false;
    }

    private void message(MinecraftClient client, String text) {
        NeptuneMod.LOGGER.info(text);
        client.inGameHud.getChatHud().addMessage(Text.literal(text));
    }
}
