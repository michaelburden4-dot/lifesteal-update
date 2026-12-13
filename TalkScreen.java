package com.lifesteal.client;

import com.lifesteal.net.TalkActionC2S;
import com.lifesteal.net.TalkStateS2C;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.text.OrderedText;
import net.minecraft.text.Text;

import java.util.List;

/**
 * Opens when you crouch + right-click a bot: shows how much they like you (the friendliness meter), what they last
 * said, and what you can say or do. Every button is just sent to the server, which answers with a fresh state.
 */
public class TalkScreen extends Screen {
    private static final int FACE = 24;
    private static final int BAR_W = 200;

    private TalkStateS2C st;

    public TalkScreen(TalkStateS2C st) {
        super(Text.literal("Talking to " + st.name()));
        this.st = st;
    }

    public String botName() {
        return st.name();
    }

    public void update(TalkStateS2C next) {
        this.st = next;
        rebuild();
    }

    /** The server answers our buttons, so the game must not be paused while this is open (single player). */
    @Override
    public boolean shouldPause() {
        return false;
    }

    @Override
    protected void init() {
        rebuild();
    }

    private int top() {
        return Math.max(8, this.height / 2 - 112);
    }

    private void rebuild() {
        this.clearChildren();
        int cx = this.width / 2;
        int y = top() + 128;
        int lx = cx - 125, rx = cx + 5, w = 120;
        boolean ch2 = (st.flags() & TalkStateS2C.F_CH2) != 0;
        boolean mate = (st.flags() & TalkStateS2C.F_TEAMMATE) != 0;
        boolean allied = (st.flags() & TalkStateS2C.F_ALLIED) != 0;

        button("Chat", TalkActionC2S.CHAT, lx, y, w, true);
        button("Give held item", TalkActionC2S.GIVE, rx, y, w, true);
        y += 24;
        button("Insult", TalkActionC2S.INSULT, lx, y, w, true);
        button("Make peace", TalkActionC2S.PEACE, rx, y, w, true);
        y += 24;
        if (ch2) {
            if (mate) {
                button("Come fight with me", TalkActionC2S.COME, lx, y, w, true);
                button("Stay at the base", TalkActionC2S.STAY, rx, y, w, true);
            } else {
                button("Ask for alliance", TalkActionC2S.ALLIANCE, lx, y, w, !allied);
                button("Ask to join their team", TalkActionC2S.JOIN, rx, y, w, (st.flags() & TalkStateS2C.F_CAN_JOIN) != 0);
                y += 24;
                button("Invite to my team", TalkActionC2S.INVITE, lx, y, w, (st.flags() & TalkStateS2C.F_CAN_INVITE) != 0);
                this.addDrawableChild(ButtonWidget.builder(Text.literal("Close"), b -> this.close())
                        .dimensions(rx, y, w, 20).build());
                return;
            }
            y += 24;
        }
        this.addDrawableChild(ButtonWidget.builder(Text.literal("Close"), b -> this.close())
                .dimensions(cx - 60, y, 120, 20).build());
    }

    private void button(String label, int action, int x, int y, int w, boolean active) {
        ButtonWidget b = ButtonWidget.builder(Text.literal(label),
                        btn -> ClientPlayNetworking.send(new TalkActionC2S(st.name(), action)))
                .dimensions(x, y, w, 20).build();
        b.active = active;
        this.addDrawableChild(b);
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        super.render(context, mouseX, mouseY, delta);
        int cx = this.width / 2;
        int y0 = top();

        drawFace(context, st.name(), cx - BAR_W / 2, y0);
        context.drawTextWithShadow(this.textRenderer, Text.literal(st.name()), cx - BAR_W / 2 + FACE + 8, y0 + 2, 0xFFFFAA00);
        String sub = st.info();
        if (st.hearts() >= 0) sub = (sub.isEmpty() ? "" : sub + "  |  ") + st.hearts() + " hearts";
        context.drawTextWithShadow(this.textRenderer, Text.literal(sub), cx - BAR_W / 2 + FACE + 8, y0 + 14, 0xFFAAAAAA);

        // the friendliness meter: red (enemy) .. grey (neutral) .. green (friend)
        int bx = cx - BAR_W / 2, by = y0 + 40;
        int[] edges = {-100, -70, -40, -15, 15, 40, 70, 100};
        int[] colors = {0xFFAA0000, 0xFFFF5555, 0xFFFFAA00, 0xFF888888, 0xFFAAFF55, 0xFF55FF55, 0xFF00AA00};
        for (int i = 0; i < colors.length; i++) {
            int x1 = bx + (edges[i] + 100) * BAR_W / 200;
            int x2 = bx + (edges[i + 1] + 100) * BAR_W / 200;
            context.fill(x1, by, x2, by + 8, colors[i]);
        }
        int mx = bx + (Math.max(-100, Math.min(100, st.relation())) + 100) * BAR_W / 200;
        context.fill(mx - 1, by - 3, mx + 2, by + 11, 0xFFFFFFFF);
        context.drawCenteredTextWithShadow(this.textRenderer,
                Text.literal(label(st.relation()) + " (" + (st.relation() > 0 ? "+" : "") + st.relation() + ")"),
                cx, by + 16, 0xFFFFFFFF);

        // what they said
        if (!st.line().isEmpty()) {
            List<OrderedText> lines = this.textRenderer.wrapLines(Text.literal(st.line()), 240);
            int ly = y0 + 76;
            for (int i = 0; i < Math.min(3, lines.size()); i++) {
                context.drawTextWithShadow(this.textRenderer, lines.get(i), cx - 120, ly + i * 11, 0xFFFFFFAA);
            }
        }
    }

    private static String label(int v) {
        if (v >= 70) return "Best friend";
        if (v >= 40) return "Friend";
        if (v >= 15) return "Friendly";
        if (v > -15) return "Neutral";
        if (v > -40) return "Unfriendly";
        if (v > -70) return "Hostile";
        return "Sworn enemy";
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
                int cx = x + pxl * s, cy = y + py * s;
                context.fill(cx, cy, cx + s, cy + s, px[py * 8 + pxl]);
            }
        }
    }

    @Override
    public void close() {
        this.client.setScreen(null);
    }
}
