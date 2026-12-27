package com.incursion;

import net.minecraft.entity.LivingEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.world.World;

public class HeartItem extends Item {
    public HeartItem(Settings settings) {
        super(settings);
    }

    @Override
    public ItemStack finishUsing(ItemStack stack, World world, LivingEntity user) {
        ItemStack result = super.finishUsing(stack, world, user);
        if (user instanceof ServerPlayerEntity player) {
            IncursionMod.onHeartEaten(player);
        }
        return result;
    }

    @Override
    public boolean hasGlint(ItemStack stack) {
        return true;
    }
}
