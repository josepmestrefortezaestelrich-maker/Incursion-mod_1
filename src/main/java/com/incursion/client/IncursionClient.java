package com.incursion.client;

import com.incursion.IncursionMod;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;

public class IncursionClient implements ClientModInitializer {
    private static boolean active;
    private static long remaining;
    private static long elapsed;
    private static long receivedAt;

    @Override
    public void onInitializeClient() {
        ClientPlayNetworking.registerGlobalReceiver(IncursionMod.SYNC, (client, handler, buf, sender) -> {
            boolean newActive = buf.readBoolean();
            long newRemaining = buf.readLong();
            long newElapsed = buf.readLong();
            client.execute(() -> {
                active = newActive;
                remaining = newRemaining;
                elapsed = newElapsed;
                receivedAt = System.nanoTime();
            });
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(() -> active = false));
        HudRenderCallback.EVENT.register((context, tickDelta) -> renderHud(context));
        // Justo después del cielo y antes del terreno: las montañas tapan el planeta.
        WorldRenderEvents.AFTER_SETUP.register(PlanetRenderer::render);
    }

    static boolean isActive() {
        return active;
    }

    /** Milisegundos desde el último aviso del servidor; con tope para que la pausa congele el reloj. */
    private static long sinceSync() {
        return Math.min(1500, (System.nanoTime() - receivedAt) / 1_000_000);
    }

    static long remaining() {
        return Math.max(0, remaining - sinceSync());
    }

    static long elapsed() {
        return elapsed + sinceSync();
    }

    private static void renderHud(DrawContext context) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (!active || client.player == null) return;

        long ms = remaining();
        long s = (ms + 999) / 1000;
        String title = "INCURSIÓN";
        String time = String.format("%02d:%02d:%02d", s / 3600, s / 60 % 60, s % 60);
        TextRenderer font = client.textRenderer;
        int width = Math.max(font.getWidth(title), font.getWidth(time)) + 10;
        int right = context.getScaledWindowWidth() - 4;
        // Baja si hay iconos de efectos de poción en esa esquina.
        int top = client.player.getStatusEffects().isEmpty() ? 4 : 56;
        boolean spell = ms <= IncursionMod.SPELL_WINDOW_MS;

        context.fill(right - width, top, right, top + 27, 0xA0000000);
        context.drawTextWithShadow(font, title, right - 5 - font.getWidth(title), top + 4, 0xFFC83C);
        context.drawTextWithShadow(font, time, right - 5 - font.getWidth(time), top + 15, spell ? 0xFF5555 : 0xFFFFFF);

        if (ms < 3000) {
            int alpha = (int) (255 * (1 - ms / 3000f));
            context.fill(0, 0, context.getScaledWindowWidth(), context.getScaledWindowHeight(), alpha << 24 | 0xFFF4D0);
        }
    }
}
