package com.incursion;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.itemgroup.v1.ItemGroupEvents;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.entity.passive.VillagerEntity;
import net.minecraft.item.FoodComponent;
import net.minecraft.item.Item;
import net.minecraft.item.ItemGroups;
import net.minecraft.network.PacketByteBuf;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvent;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.Identifier;
import net.minecraft.util.Rarity;
import net.minecraft.util.WorldSavePath;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.Heightmap;
import net.minecraft.world.World;
import net.minecraft.world.gen.chunk.ChunkGenerator;
import net.minecraft.world.gen.noise.NoiseConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

public class IncursionMod implements ModInitializer {
    public static final String ID = "incursion";
    public static final Logger LOGGER = LoggerFactory.getLogger(ID);

    /** Duración total: 8 horas reales. */
    public static final long TOTAL_MS = 8L * 60 * 60 * 1000;
    /** Ventana del hechizo: últimos 5 minutos. */
    public static final long SPELL_WINDOW_MS = 5L * 60 * 1000;
    /** Al lanzar el hechizo, la colisión llega en 10 segundos. */
    private static final long SPELL_IMPACT_MS = 10_000;

    public static final Identifier SYNC = new Identifier(ID, "sync");
    public static final RegistryKey<World> FUSED_WORLD =
            RegistryKey.of(RegistryKeys.WORLD, new Identifier(ID, "mundo_fusionado"));

    public static final Item HEART = new HeartItem(new Item.Settings()
            .maxCount(1).rarity(Rarity.EPIC)
            .food(new FoodComponent.Builder().hunger(8).saturationModifier(1.2f).alwaysEdible().build()));

    private static long lastNano;
    private static int ticks;
    private static Path worldToDelete;

    @Override
    public void onInitialize() {
        Registry.register(Registries.ITEM, new Identifier(ID, "corazon_del_mundo"), HEART);
        ItemGroupEvents.modifyEntriesEvent(ItemGroups.FOOD_AND_DRINK).register(entries -> entries.add(HEART));

        CommandRegistrationCallback.EVENT.register((dispatcher, access, environment) -> {
            dispatcher.register(command("Incursion"));
            dispatcher.register(command("incursion"));
        });

        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            worldToDelete = null;
            lastNano = 0;
        });
        ServerTickEvents.END_SERVER_TICK.register(IncursionMod::tick);
        // Se dispara cuando el mundo ya está guardado y cerrado.
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> deleteWorld());

        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            if (entity instanceof VillagerEntity && source.getAttacker() instanceof ServerPlayerEntity player) {
                onVillagerKilled(player);
            }
        });
    }

    private static LiteralArgumentBuilder<ServerCommandSource> command(String name) {
        return CommandManager.literal(name)
                .requires(IncursionMod::canUse)
                .then(CommandManager.literal("start").executes(c -> start(c.getSource())))
                // Para probar el mod sin esperar 8 horas.
                .then(CommandManager.literal("tiempo")
                        .then(CommandManager.argument("segundos", IntegerArgumentType.integer(1, (int) (TOTAL_MS / 1000)))
                                .executes(c -> setTime(c.getSource(), IntegerArgumentType.getInteger(c, "segundos")))));
    }

    /** Operadores, o el dueño de la partida de un jugador aunque no tenga trucos. */
    private static boolean canUse(ServerCommandSource source) {
        if (source.hasPermissionLevel(2)) return true;
        ServerPlayerEntity player = source.getPlayer();
        return player != null && source.getServer().isHost(player.getGameProfile());
    }

    private static int start(ServerCommandSource source) {
        MinecraftServer server = source.getServer();
        IncursionState state = IncursionState.get(server);
        if (state.active || state.fused) {
            source.sendError(Text.literal(state.active ? "Ya hay una incursión en marcha." : "Los mundos ya se han fusionado."));
            return 0;
        }
        state.active = true;
        state.saved = false;
        state.remaining = TOTAL_MS;
        state.elapsed = 0;
        state.killers.clear();
        state.markDirty();
        lastNano = 0;
        say(server, "El cielo se abre: otra Tierra se acerca. Quedan 8 horas.", Formatting.GOLD);
        sound(server, SoundEvents.BLOCK_END_PORTAL_SPAWN);
        syncAll(server, state);
        return 1;
    }

    private static int setTime(ServerCommandSource source, int seconds) {
        IncursionState state = IncursionState.get(source.getServer());
        if (!state.active || state.saved) {
            source.sendError(Text.literal("No hay ninguna incursión cuyo tiempo se pueda cambiar."));
            return 0;
        }
        long before = state.remaining;
        state.remaining = seconds * 1000L;
        state.markDirty();
        announce(source.getServer(), before, state.remaining);
        syncAll(source.getServer(), state);
        return 1;
    }

    private static void tick(MinecraftServer server) {
        if (worldToDelete != null) return;
        ticks++;
        IncursionState state = IncursionState.get(server);

        if (state.active) {
            // Tiempo real, no ticks: el lag no alarga la cuenta. En pausa no avanza.
            long now = System.nanoTime();
            long delta = lastNano == 0 ? 50 : Math.min(10_000, (now - lastNano) / 1_000_000);
            lastNano += lastNano == 0 ? now : delta * 1_000_000;
            if (now - lastNano > 1_000_000_000L) lastNano = now;

            long before = state.remaining;
            state.remaining = Math.max(0, before - delta);
            state.elapsed += delta;
            state.markDirty();
            announce(server, before, state.remaining);
            if (state.remaining == 0) {
                impact(server, state);
                return;
            }
            if (ticks % 20 == 0) syncAll(server, state);
        } else {
            lastNano = 0;
            if (ticks % 20 == 0) syncAll(server, state);
        }

        // Tras la fusión, el antiguo Overworld deja de ser accesible.
        if (state.fused && ticks % 20 == 0) {
            for (ServerPlayerEntity player : players(server)) {
                if (player.isAlive() && player.getWorld().getRegistryKey() == World.OVERWORLD) {
                    sendToFused(server, state, player);
                }
            }
        }
    }

    private static void announce(MinecraftServer server, long before, long now) {
        if (before > SPELL_WINDOW_MS && now <= SPELL_WINDOW_MS) {
            say(server, "¡Últimos 5 minutos! Mata a un aldeano y come el Corazón del Mundo.", Formatting.RED);
            sound(server, SoundEvents.ENTITY_LIGHTNING_BOLT_THUNDER);
        }
        if (now <= 60_000 && now > 0 && before / 10_000 != now / 10_000) {
            sound(server, SoundEvents.ENTITY_LIGHTNING_BOLT_THUNDER);
        }
    }

    private static void onVillagerKilled(ServerPlayerEntity player) {
        IncursionState state = IncursionState.get(player.getServer());
        if (!state.active || state.saved) return;
        if (state.remaining > SPELL_WINDOW_MS) {
            player.sendMessage(Text.literal("Aún es pronto: el sacrificio solo vale en los últimos 5 minutos.").formatted(Formatting.GRAY), false);
            return;
        }
        state.killers.add(player.getUuid());
        state.markDirty();
        player.sendMessage(Text.literal("El sacrificio está hecho. Come el Corazón del Mundo.").formatted(Formatting.DARK_PURPLE), false);
    }

    static void onHeartEaten(ServerPlayerEntity player) {
        MinecraftServer server = player.getServer();
        IncursionState state = IncursionState.get(server);
        if (!state.active || state.saved) return;
        if (state.remaining > SPELL_WINDOW_MS) {
            player.sendMessage(Text.literal("El hechizo falla: aún no son los últimos 5 minutos.").formatted(Formatting.GRAY), false);
            return;
        }
        if (!state.killers.contains(player.getUuid())) {
            player.sendMessage(Text.literal("El hechizo falla: antes debes matar a un aldeano.").formatted(Formatting.GRAY), false);
            return;
        }
        state.saved = true;
        state.remaining = Math.min(state.remaining, SPELL_IMPACT_MS);
        state.markDirty();
        say(server, "¡El hechizo se ha realizado! Los dos mundos van a fusionarse.", Formatting.GOLD);
        sound(server, SoundEvents.BLOCK_END_PORTAL_SPAWN);
        syncAll(server, state);
    }

    private static void impact(MinecraftServer server, IncursionState state) {
        state.active = false;
        lastNano = 0;
        sound(server, SoundEvents.ENTITY_GENERIC_EXPLODE);

        if (state.saved) {
            state.fused = true;
            state.markDirty();
            syncAll(server, state);
            for (ServerPlayerEntity player : players(server)) {
                if (player.isAlive()) sendToFused(server, state, player);
            }
            say(server, "Los universos se han fusionado en un mundo nuevo.", Formatting.GREEN);
            return;
        }

        state.markDirty();
        worldToDelete = server.getSavePath(WorldSavePath.ROOT).toAbsolutePath().normalize();
        Text message = Text.literal("Las dos Tierras han colisionado.\nTu mundo ha dejado de existir.").formatted(Formatting.RED);
        for (ServerPlayerEntity player : players(server)) {
            player.networkHandler.disconnect(message);
        }
        server.stop(false);
    }

    private static void sendToFused(MinecraftServer server, IncursionState state, ServerPlayerEntity player) {
        ServerWorld world = server.getWorld(FUSED_WORLD);
        if (world == null) {
            LOGGER.error("No se ha cargado la dimensión {}", FUSED_WORLD.getValue());
            return;
        }
        if (state.spawn == null) {
            state.spawn = findSpawn(world);
            state.markDirty();
        }
        BlockPos pos = state.spawn;
        player.stopRiding();
        player.fallDistance = 0;
        player.teleport(world, pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5, player.getYaw(), player.getPitch());
        if (player.getSpawnPointDimension() != FUSED_WORLD) {
            player.setSpawnPoint(FUSED_WORLD, pos, 0f, true, false);
        }
    }

    /** Busca tierra firme en espiral sin generar chunks y luego genera solo el elegido. */
    private static BlockPos findSpawn(ServerWorld world) {
        ChunkGenerator generator = world.getChunkManager().getChunkGenerator();
        NoiseConfig noise = world.getChunkManager().getNoiseConfig();
        int x = 8;
        int z = 8;
        search:
        for (int ring = 0; ring <= 24; ring++) {
            for (int dx = -ring; dx <= ring; dx++) {
                for (int dz = -ring; dz <= ring; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != ring) continue;
                    int cx = dx * 96 + 8;
                    int cz = dz * 96 + 8;
                    int floor = generator.getHeight(cx, cz, Heightmap.Type.OCEAN_FLOOR_WG, world, noise);
                    if (floor > 64 && floor < 110) {
                        x = cx;
                        z = cz;
                        break search;
                    }
                }
            }
        }
        world.getChunk(x >> 4, z >> 4);
        return new BlockPos(x, world.getTopY(Heightmap.Type.MOTION_BLOCKING, x, z), z);
    }

    private static void deleteWorld() {
        Path root = worldToDelete;
        worldToDelete = null;
        if (root == null) return;
        if (!Files.exists(root.resolve("level.dat"))) {
            LOGGER.error("{} no parece un mundo; no se borra nada", root);
            return;
        }
        // Files.walk no sigue enlaces simbólicos: nunca sale de la carpeta del mundo.
        List<Path> paths;
        try (Stream<Path> walk = Files.walk(root)) {
            paths = walk.sorted(Comparator.reverseOrder()).toList();
        } catch (IOException e) {
            LOGGER.error("No se ha podido leer el mundo", e);
            return;
        }
        for (Path path : paths) {
            try {
                Files.deleteIfExists(path);
            } catch (IOException e) {
                LOGGER.error("No se ha podido borrar {}", path, e);
            }
        }
        LOGGER.info("Mundo destruido por la incursión: {}", root);
    }

    private static List<ServerPlayerEntity> players(MinecraftServer server) {
        return new ArrayList<>(server.getPlayerManager().getPlayerList());
    }

    private static void say(MinecraftServer server, String text, Formatting color) {
        server.getPlayerManager().broadcast(Text.literal(text).formatted(color), false);
    }

    private static void sound(MinecraftServer server, SoundEvent sound) {
        for (ServerPlayerEntity player : players(server)) {
            player.playSound(sound, SoundCategory.MASTER, 1f, 0.7f);
        }
    }

    private static void syncAll(MinecraftServer server, IncursionState state) {
        for (ServerPlayerEntity player : players(server)) {
            if (!ServerPlayNetworking.canSend(player, SYNC)) continue;
            PacketByteBuf buf = PacketByteBufs.create();
            buf.writeBoolean(state.active);
            buf.writeLong(state.remaining);
            buf.writeLong(state.elapsed);
            ServerPlayNetworking.send(player, SYNC, buf);
        }
    }
}
