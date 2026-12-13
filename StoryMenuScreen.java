package com.lifesteal.client;

import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.text.Text;

/** Main Lifesteal Story Mode menu, shown when you load into the world called "Lifesteal". */
public class StoryMenuScreen extends Screen {
    public StoryMenuScreen() {
        super(Text.literal("Lifesteal Story Mode"));
    }

    @Override
    protected void init() {
        int cx = this.width / 2;
        int y = this.height / 2 - 40;
        this.addDrawableChild(ButtonWidget.builder(Text.literal("Chapters"),
                        b -> this.client.setScreen(new ChaptersScreen(this)))
                .dimensions(cx - 100, y, 200, 20).build());
        this.addDrawableChild(ButtonWidget.builder(Text.literal("Join Team"),
                        b -> this.client.setScreen(new JoinTeamScreen(this)))
                .dimensions(cx - 100, y + 24, 200, 20).build());
        this.addDrawableChild(ButtonWidget.builder(Text.literal("Skill Level"),
                        b -> this.client.setScreen(new SkillLevelScreen(this)))
                .dimensions(cx - 100, y + 48, 200, 20).build());
        this.addDrawableChild(ButtonWidget.builder(Text.literal("Close"), b -> this.close())
                .dimensions(cx - 100, y + 84, 200, 20).build());
    }

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        super.render(context, mouseX, mouseY, delta);
        context.drawCenteredTextWithShadow(this.textRenderer, this.title, this.width / 2, this.height / 2 - 70, 0xFFFFAA00);
    }
}
