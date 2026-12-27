package com.incursion;

import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtElement;
import net.minecraft.nbt.NbtList;
import net.minecraft.nbt.NbtString;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.PersistentState;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/** Estado de la incursión; se guarda con el mundo. */
public class IncursionState extends PersistentState {
    public boolean active;
    public boolean saved;
    public boolean fused;
    public long remaining;
    public long elapsed;
    public BlockPos spawn;
    public final Set<UUID> killers = new HashSet<>();

    public static IncursionState get(MinecraftServer server) {
        return server.getOverworld().getPersistentStateManager()
                .getOrCreate(IncursionState::read, IncursionState::new, "incursion");
    }

    private static IncursionState read(NbtCompound nbt) {
        IncursionState state = new IncursionState();
        state.active = nbt.getBoolean("active");
        state.saved = nbt.getBoolean("saved");
        state.fused = nbt.getBoolean("fused");
        state.remaining = nbt.getLong("remaining");
        state.elapsed = nbt.getLong("elapsed");
        if (nbt.contains("spawn")) state.spawn = BlockPos.fromLong(nbt.getLong("spawn"));
        NbtList list = nbt.getList("killers", NbtElement.STRING_TYPE);
        for (int i = 0; i < list.size(); i++) state.killers.add(UUID.fromString(list.getString(i)));
        return state;
    }

    @Override
    public NbtCompound writeNbt(NbtCompound nbt) {
        nbt.putBoolean("active", active);
        nbt.putBoolean("saved", saved);
        nbt.putBoolean("fused", fused);
        nbt.putLong("remaining", remaining);
        nbt.putLong("elapsed", elapsed);
        if (spawn != null) nbt.putLong("spawn", spawn.asLong());
        NbtList list = new NbtList();
        for (UUID id : killers) list.add(NbtString.of(id.toString()));
        nbt.put("killers", list);
        return nbt;
    }
}
