package com.lifesteal.client;

import com.lifesteal.SkillLevels;
import com.lifesteal.TeamRoster;
import com.lifesteal.net.SkillActionC2S;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.text.Text;

import java.util.ArrayList;
import java.util.List;

/** Everybody's skill level (1-10). Chapter bots are put into teams by this, and better players work faster. */
public class SkillLevelScreen extends Screen {
    private static final int ROW_H = 24;
    private static final int FACE = 16;

    private final Screen parent;
    private int page = 0;
    private final List<Row> rows = new ArrayList<>();

    private record Row(String name, int x, int y, int colW) {}

    public SkillLevelScreen(Screen parent) {
        super(Text.literal("Skill Level"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        rebuild();
    }

    public void rebuild() {
        this.clearChildren();
        this.rows.clear();

        List<String> roster = TeamRoster.NAMES;
        int cols = this.width >= 440 ? 2 : 1;
        int colW = cols == 2 ? 205 : Math.min(this.width - 20, 220);
        int listTop = 40;
        int perCol = Math.max(1, (this.height - listTop - 36) / ROW_H);
        int perPage = perCol * cols;
        int pages = Math.max(1, (roster.size() + perPage - 1) / perPage);
        page = Math.max(0, Math.min(page, pages - 1));

        int totalW = cols * colW + (cols - 1) * 10;
        int left = (this.width - totalW) / 2;

        for (int i = 0; i < perPage; i++) {
            int idx = page * perPage + i;
            if (idx >= roster.size()) break;
            String name = roster.get(idx);
            int x = left + (i / perCol) * (colW + 10);
            int y = listTop + (i % perCol) * ROW_H;
            rows.add(new Row(name, x, y, colW));

            int level = level(name);
            ButtonWidget minus = ButtonWidget.builder(Text.literal("-"), b ->
                            ClientPlayNetworking.send(new SkillActionC2S(name, -1)))
                    .dimensions(x + colW - 44, y, 20, 20).build();
            minus.active = level > SkillLevels.MIN;
            this.addDrawableChild(minus);
            ButtonWidget plus = ButtonWidget.builder(Text.literal("+"), b ->
                            ClientPlayNetworking.send(new SkillActionC2S(name, 1)))
                    .dimensions(x + colW - 22, y, 20, 20).build();
            plus.active = level < SkillLevels.MAX;
            this.addDrawableChild(plus);
        }

        int by = this.height - 28;
        ButtonWidget prev = ButtonWidget.builder(Text.literal("<"), b -> { page--; rebuild(); })
                .dimensions(this.width / 2 - 100, by, 40, 20).build();
        prev.active = page > 0;
        this.addDrawableChild(prev);
        this.addDrawableChild(ButtonWidget.builder(Text.literal("Back"), b -> this.close())
                .dimensions(this.width / 2 - 50, by, 100, 20).build());
        ButtonWidget next = ButtonWidget.builder(Text.literal(">"), b -> { page++; rebuild(); })
                .dimensions(this.width / 2 + 60, by, 40, 20).build();
        next.active = page < pages - 1;
        this.addDrawableChild(next);
    }

    private static int level(String name) {
        Integer v = LifestealClient.skills.get(name);
        return v != null ? v : SkillLevels.defaultFor(name);
    }

    private static int color(int level) {
        if (level >= 9) return 0xFFFF55FF;
        if (level >= 7) return 0xFF55FF55;
        if (level >= 5) return 0xFFFFFF55;
        if (level >= 3) return 0xFFFFAA00;
        return 0xFFFF5555;
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        super.render(context, mouseX, mouseY, delta);
        context.drawCenteredTextWithShadow(this.textRenderer, this.title, this.width / 2, 12, 0xFFFFAA00);
        context.drawCenteredTextWithShadow(this.textRenderer,
                Text.literal("1 = rookie, 10 = best of the best. Used to build bot teams."), this.width / 2, 26, 0xFFAAAAAA);

        for (Row row : rows) {
            drawFace(context, row.name(), row.x(), row.y() + 2);
            context.drawTextWithShadow(this.textRenderer, Text.literal(row.name()), row.x() + FACE + 6, row.y() + 6, 0xFFFFFFFF);
            int lv = level(row.name());
            String label = lv + " " + SkillLevels.tier(lv);
            int w = this.textRenderer.getWidth(label);
            context.drawTextWithShadow(this.textRenderer, Text.literal(label),
                    row.x() + row.colW() - 50 - w, row.y() + 6, color(lv));
        }
    }

    private void drawFace(DrawContext context, String name, int x, int y) {
        int[] px = FaceCache.get(name);
        if (px == null || px.length != 64) {
            context.fill(x, y, x + FACE, y + FACE, 0xFF555555);
            return;
        }
        int s = FACE / 8;
        for (int py = 0; py < 8; py++) {
            for (int pxl = 0; pxl < 8; pxl++) {
                int cx = x + pxl * s;
                int cy = y + py * s;
                context.fill(cx, cy, cx + s, cy + s, px[py * 8 + pxl]);
            }
        }
    }

    @Override
    public void close() {
        this.client.setScreen(parent);
    }
}
