package com.lifesteal.client;

import com.lifesteal.net.ChapterActionC2S;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.text.Text;

import java.util.List;

/** The Chapters section: pick a chapter to play (or stop the one that's running). */
public class ChaptersScreen extends Screen {
    private final Screen parent;

    public ChaptersScreen(Screen parent) {
        super(Text.literal("Chapters"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        int cx = this.width / 2;
        int y = this.height / 2 - 40;

        this.addDrawableChild(ButtonWidget.builder(Text.literal("Chapter 1: We Are Lifesteal"), b -> {
                    ClientPlayNetworking.send(new ChapterActionC2S(1, true));
                    this.client.setScreen(null); // get out of the way so you can watch it happen
                })
                .dimensions(cx - 110, y, 220, 20).build());

        this.addDrawableChild(ButtonWidget.builder(Text.literal("Chapter 2: The First Wars"), b -> {
                    ClientPlayNetworking.send(new ChapterActionC2S(2, true));
                    this.client.setScreen(null);
                })
                .dimensions(cx - 110, y + 24, 220, 20).build());

        this.addDrawableChild(ButtonWidget.builder(Text.literal("Chapter 3: The Bounty Hunters"), b -> {
                    ClientPlayNetworking.send(new ChapterActionC2S(3, true));
                    this.client.setScreen(null);
                })
                .dimensions(cx - 110, y + 48, 220, 20).build());

        this.addDrawableChild(ButtonWidget.builder(Text.literal("Stop Chapter (remove bots)"), b ->
                        ClientPlayNetworking.send(new ChapterActionC2S(1, false)))
                .dimensions(cx - 110, y + 84, 220, 20).build());
        this.addDrawableChild(ButtonWidget.builder(Text.literal("Back"), b -> this.close())
                .dimensions(cx - 110, y + 108, 220, 20).build());
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        super.render(context, mouseX, mouseY, delta);
        context.drawCenteredTextWithShadow(this.textRenderer, this.title, this.width / 2, this.height / 2 - 78, 0xFFFFAA00);
        List<String> team = LifestealClient.team;
        String t = "Your team: " + (team.isEmpty() ? "just you (pick teammates under Join Team)" : String.join(", ", team));
        context.drawCenteredTextWithShadow(this.textRenderer, Text.literal(t), this.width / 2, this.height / 2 - 62, 0xFFFFFFFF);
    }

    @Override
    public void close() {
        this.client.setScreen(parent);
    }
}
