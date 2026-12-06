package com.sevensins.music.ui;

import com.sevensins.music.manager.MusicManager;
import net.minecraft.client.gui.Click;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.input.KeyInput;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

/**
 * Invisible screen that only frees the mouse cursor so the Dynamic Island (drawn by the HUD)
 * can be clicked during gameplay. Click outside the island, or press ESC, to go back to playing.
 */
public final class IslandScreen extends Screen {
    public IslandScreen() {
        super(Text.literal("7Sins Island"));
    }

    @Override
    protected void applyBlur(DrawContext context) { }

    @Override
    public void renderBackground(DrawContext context, int mouseX, int mouseY, float delta) { }

    @Override
    public boolean shouldPause() { return false; }

    @Override
    public boolean mouseClicked(Click click, boolean doubled) {
        if (!MusicManager.get().island().click(click.x(), click.y())) close();
        return true;
    }

    @Override
    public boolean keyPressed(KeyInput input) {
        if (input.key() == GLFW.GLFW_KEY_ESCAPE) {
            close();
            return true;
        }
        return super.keyPressed(input);
    }
}
