package pl.farmbot;

import java.util.Locale;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.text.Text;

public class FarmBotScreen extends Screen {
   public FarmBotScreen() {
      super(Text.literal("FarmBot"));
   }

   protected void init() {
      int cx = this.width / 2;
      int y = this.height / 2 + 62;
      this.addDrawableChild(
         ButtonWidget.builder(Text.literal("Start"), b -> FarmBot.begin(FarmBot.Mode.BOTH)).dimensions(cx - 102, y, 66, 20).build()
      );
      this.addDrawableChild(
         ButtonWidget.builder(Text.literal("Stop"), b -> FarmBot.stop("FarmBot STOP")).dimensions(cx - 33, y, 66, 20).build()
      );
      this.addDrawableChild(ButtonWidget.builder(Text.literal("Reset"), b -> FarmBot.resetStats()).dimensions(cx + 36, y, 66, 20).build());
   }

   public boolean shouldPause() {
      return false;
   }

   public void renderBackground(DrawContext ctx, int mouseX, int mouseY, float delta) {
   }

   public void render(DrawContext ctx, int mouseX, int mouseY, float delta) {
      int w = 230;
      int h = 170;
      int x = (this.width - w) / 2;
      int y = (this.height - h) / 2 - 8;
      ctx.fill(0, 0, this.width, this.height, 1711276032);
      ctx.fill(x, y, x + w, y + h, -535818216);
      ctx.fill(x, y, x + w, y + 1, -11141291);
      super.render(ctx, mouseX, mouseY, delta);
      long sec = FarmBot.runTicks / 20L;
      double money = (double)FarmBot.harvested * 0.88;
      double hours = (double)FarmBot.runTicks / 72000.0;
      double perHour = hours > 0.0 ? money / hours : 0.0;
      int tx = x + 12;
      int ty = y + 10;
      this.line(ctx, "FarmBot", tx, ty, -11141291);
      this.line(ctx, "Stan: " + (FarmBot.running ? "działa (" + FarmBot.mode + ")" : "zatrzymany"), tx, ty + 16, -1);
      this.line(ctx, String.format("Czas pracy: %02d:%02d:%02d", sec / 3600L, sec / 60L % 60L, sec % 60L), tx, ty + 30, -1);
      this.line(ctx, "Zniszczone (zebrane): " + FarmBot.harvested, tx, ty + 44, -1);
      this.line(ctx, "Zasadzone: " + FarmBot.planted, tx, ty + 58, -1);
      this.line(ctx, "Odłożenia do skrzyni: " + FarmBot.deposits, tx, ty + 72, -1);
      this.line(ctx, String.format(Locale.US, "Zarobek: %.2f$  (%.2f$ / szt.)", money, 0.88), tx, ty + 90, -10166);
      this.line(ctx, String.format(Locale.US, "Zarobek na godzinę: %.2f$", perHour), tx, ty + 104, -10166);
      this.line(ctx, "Bot jest wstrzymany, gdy to okno jest otwarte.", tx, ty + 124, -6710887);
   }

   private void line(DrawContext ctx, String s, int x, int y, int color) {
      ctx.drawTextWithShadow(this.textRenderer, Text.literal(s), x, y, color);
   }
}
