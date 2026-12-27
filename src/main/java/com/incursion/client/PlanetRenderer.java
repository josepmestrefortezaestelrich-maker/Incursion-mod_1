package com.incursion.client;

import com.incursion.IncursionMod;
import com.mojang.blaze3d.systems.RenderSystem;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.client.render.BufferRenderer;
import net.minecraft.client.render.GameRenderer;
import net.minecraft.client.render.Tessellator;
import net.minecraft.client.render.VertexFormat;
import net.minecraft.client.render.VertexFormats;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.World;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/** Dibuja en el cielo el destello, el portal dorado y la otra Tierra. */
final class PlanetRenderer {
    private static final Identifier EARTH = new Identifier(IncursionMod.ID, "textures/environment/tierra.png");
    private static final float DISTANCE = 100f;
    private static final float START_SIZE = 0.07f;
    private static final float END_SIZE = 0.97f;
    private static final int STACKS = 32;
    private static final int SLICES = 64;

    /** Dirección del planeta: hacia el sur, a 55 grados de altura. */
    private static final Vector3f DIR = new Vector3f(0f, 0.819f, 0.574f).normalize();
    private static final Vector3f RIGHT = new Vector3f(1f, 0f, 0f);
    private static final Vector3f UP = new Vector3f(DIR).cross(RIGHT).normalize();
    private static final Vector3f LIGHT = new Vector3f(-0.6f, 0.1f, -0.8f).normalize();

    private PlanetRenderer() {
    }

    static void render(WorldRenderContext context) {
        if (!IncursionClient.isActive() || context.world().getRegistryKey() != World.OVERWORLD) return;

        Matrix4f matrix = context.matrixStack().peek().getPositionMatrix();
        float seconds = IncursionClient.elapsed() / 1000f;
        float progress = MathHelper.clamp(1f - IncursionClient.remaining() / (float) IncursionMod.TOTAL_MS, 0f, 1f);
        // Se acerca a velocidad constante: al principio apenas crece y al final llena el cielo.
        float size = START_SIZE / (1f - progress * (1f - START_SIZE / END_SIZE));
        float emerge = smooth((seconds - 5f) / 15f);

        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableDepthTest();
        RenderSystem.depthMask(false);
        RenderSystem.disableCull();
        RenderSystem.setShaderColor(1f, 1f, 1f, 1f);

        float portal = smooth((seconds - 1.5f) / 5f) * (1f - smooth((seconds - 60f) / 30f));
        if (portal > 0f) {
            float r = 20f * portal;
            ring(matrix, 0f, r * 0.8f, 0xFFF0B0, 0.35f * portal, 0xFFB020, 0.75f * portal);
            ring(matrix, r * 0.8f, r, 0xFFB020, 0.95f * portal, 0xFFE070, portal);
            ring(matrix, r, r * 1.5f, 0xFFC040, 0.6f * portal, 0xFFA000, 0f);
        }
        if (emerge > 0f) {
            float radius = DISTANCE * size * emerge;
            // Borde visible de la esfera, llevado al plano del centro.
            float edge = radius / MathHelper.sqrt(1f - (radius / DISTANCE) * (radius / DISTANCE));
            ring(matrix, edge * 0.95f, edge * 1.12f, 0x80C0FF, 0.55f, 0x4090FF, 0f);
            sphere(matrix, radius, seconds * 0.01f);
        }
        float flash = smooth(seconds / 1.5f) * (1f - smooth((seconds - 1.5f) / 4f));
        if (flash > 0f) {
            ring(matrix, 0f, 70f * flash, 0xFFF8D8, flash, 0xFFC030, 0f);
        }

        RenderSystem.enableCull();
        RenderSystem.depthMask(true);
        RenderSystem.enableDepthTest();
        RenderSystem.disableBlend();
    }

    private static void sphere(Matrix4f matrix, float radius, float spin) {
        RenderSystem.setShader(GameRenderer::getPositionTexColorProgram);
        RenderSystem.setShaderTexture(0, EARTH);
        BufferBuilder buffer = Tessellator.getInstance().getBuffer();
        buffer.begin(VertexFormat.DrawMode.QUADS, VertexFormats.POSITION_TEXTURE_COLOR);
        for (int i = 0; i < STACKS; i++) {
            for (int j = 0; j < SLICES; j++) {
                Vector3f n = normal(i + 0.5f, j + 0.5f, spin);
                // Solo la cara que mira a la cámara.
                if (n.dot(DIR) * DISTANCE + radius > radius * 0.02f) continue;
                vertex(buffer, matrix, radius, i, j, spin);
                vertex(buffer, matrix, radius, i + 1, j, spin);
                vertex(buffer, matrix, radius, i + 1, j + 1, spin);
                vertex(buffer, matrix, radius, i, j + 1, spin);
            }
        }
        BufferRenderer.drawWithGlobalProgram(buffer.end());
    }

    private static Vector3f normal(float stack, float slice, float spin) {
        float theta = (float) Math.PI * stack / STACKS;
        float phi = -2f * (float) Math.PI * slice / SLICES + spin;
        float ring = MathHelper.sin(theta);
        float a = ring * MathHelper.cos(phi);
        float b = MathHelper.cos(theta);
        float c = ring * MathHelper.sin(phi);
        // Ejes propios: los polos quedan arriba y abajo vistos desde el suelo.
        return new Vector3f(RIGHT).mul(a).add(new Vector3f(UP).mul(b)).add(new Vector3f(DIR).mul(c));
    }

    private static void vertex(BufferBuilder buffer, Matrix4f matrix, float radius, int stack, int slice, float spin) {
        Vector3f n = normal(stack, slice, spin);
        float light = MathHelper.clamp(0.45f + 0.65f * n.dot(LIGHT), 0.3f, 1f);
        int shade = (int) (255 * light);
        buffer.vertex(matrix,
                        DIR.x * DISTANCE + n.x * radius,
                        DIR.y * DISTANCE + n.y * radius,
                        DIR.z * DISTANCE + n.z * radius)
                .texture(slice / (float) SLICES, stack / (float) STACKS)
                .color(shade, shade, shade, 255)
                .next();
    }

    /** Anillo (o disco si inner es 0) de cara a la cámara, con degradado de dentro afuera. */
    private static void ring(Matrix4f matrix, float inner, float outer, int c1, float a1, int c2, float a2) {
        RenderSystem.setShader(GameRenderer::getPositionColorProgram);
        BufferBuilder buffer = Tessellator.getInstance().getBuffer();
        buffer.begin(VertexFormat.DrawMode.TRIANGLE_STRIP, VertexFormats.POSITION_COLOR);
        for (int i = 0; i <= 64; i++) {
            float angle = 2f * (float) Math.PI * i / 64;
            float x = MathHelper.cos(angle);
            float y = MathHelper.sin(angle);
            point(buffer, matrix, x * inner, y * inner, c1, a1);
            point(buffer, matrix, x * outer, y * outer, c2, a2);
        }
        BufferRenderer.drawWithGlobalProgram(buffer.end());
    }

    private static void point(BufferBuilder buffer, Matrix4f matrix, float x, float y, int rgb, float alpha) {
        buffer.vertex(matrix,
                        DIR.x * DISTANCE + RIGHT.x * x + UP.x * y,
                        DIR.y * DISTANCE + RIGHT.y * x + UP.y * y,
                        DIR.z * DISTANCE + RIGHT.z * x + UP.z * y)
                .color(rgb >> 16 & 255, rgb >> 8 & 255, rgb & 255, (int) (255 * MathHelper.clamp(alpha, 0f, 1f)))
                .next();
    }

    private static float smooth(float t) {
        float x = MathHelper.clamp(t, 0f, 1f);
        return x * x * (3f - 2f * x);
    }
}
