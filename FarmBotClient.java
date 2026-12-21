package pl.farmbot;

import net.fabricmc.api.ClientModInitializer;

public class FarmBotClient implements ClientModInitializer {
   public void onInitializeClient() {
      FarmBot.init();
   }
}
