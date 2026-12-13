package com.lifesteal.client;

import com.lifesteal.TeamRoster;
import com.lifesteal.net.TeamActionC2S;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.text.Text;

import java.util.ArrayList;
import java.util.List;

/** Pick up to 3 teammates: face + name, a "+" to add and a "-" to remove. */
public class JoinTeamScreen extends Screen {
    private static final int ROW_H = 24;
    private static final int FACE = 16; // 8 pixels * 2

    private final Screen parent;
    private int page = 0;
    private int perPage = 1;
    private int cols = 1;
    private int colW = 200;
    private int listTop = 48;
    /** Rows drawn this frame: name + position, filled in by rebuild(). */
    private final List<Row> rows = new ArrayList<>();

    private record Row(String name, int x, int y, boolean onTeam) {}

    public JoinTeamScreen(Screen parent) {
        super(Text.literal("Join Team"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        rebuild();
    }

    public void rebuild() {
        this.clearChildren();
        this.rows.clear();

        String me = this.client != null && this.client.player != null
                ? this.client.player.getGameProfile().name() : "";
        List<String> roster = new ArrayList<>();
        for (String n : TeamRoster.NAMES) if (!n.equalsIgnoreCase(me)) roster.add(n);

        List<String> team = LifestealClient.team;
        boolean full = team.size() >= TeamRoster.MAX_TEAMMATES;

        cols = this.width >= 440 ? 2 : 1;
        colW = cols == 2 ? 205 : Math.min(this.width - 20, 220);
        int perCol = Math.max(1, (this.height - listTop - 36) / ROW_H);
        perPage = perCol * cols;
        int pages = Math.max(1, (roster.size() + perPage - 1) / perPage);
        page = Math.max(0, Math.min(page, pages - 1));

        int totalW = cols * colW + (cols - 1) * 10;
        int left = (this.width - totalW) / 2;

        for (int i = 0; i < perPage; i++) {
            int idx = page * perPage + i;
            if (idx >= roster.size()) break;
            String name = roster.get(idx);
            int col = i / perCol;
            int row = i % perCol;
            int x = left + col * (colW + 10);
            int y = listTop + row * ROW_H;
            boolean onTeam = team.stream().anyMatch(name::equalsIgnoreCase);
            rows.add(new Row(name, x, y, onTeam));

            ButtonWidget btn = ButtonWidget.builder(Text.literal(onTeam ? "-" : "+"), b ->
                            ClientPlayNetworking.send(new TeamActionC2S(!onTeam, name)))
                    .dimensions(x + colW - 22, y, 20, 20).build();
            btn.active = onTeam || !full;
            this.addDrawableChild(btn);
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

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        super.render(context, mouseX, mouseY, delta);
        context.drawCenteredTextWithShadow(this.textRenderer, this.title, this.width / 2, 12, 0xFFFFAA00);

        List<String> team = LifestealClient.team;
        String teamText = "Your team (" + team.size() + "/" + TeamRoster.MAX_TEAMMATES + "): "
                + (team.isEmpty() ? "nobody yet" : String.join(", ", team));
        context.drawCenteredTextWithShadow(this.textRenderer, Text.literal(teamText), this.width / 2, 28, 0xFFFFFFFF);

        for (Row row : rows) {
            drawFace(context, row.name(), row.x(), row.y() + 2);
            context.drawTextWithShadow(this.textRenderer, Text.literal(row.name()),
                    row.x() + FACE + 6, row.y() + 6, row.onTeam() ? 0xFF55FF55 : 0xFFFFFFFF);
        }
    }

    private void drawFace(DrawContext context, String name, int x, int y) {
        int[] px = FaceCache.get(name);
        if (px == null || px.length != 64) {
            // still loading, or the download failed: grey box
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
