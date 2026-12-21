package pl.farmbot;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.block.BarrelBlock;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.ChestBlock;
import net.minecraft.block.CropBlock;
import net.minecraft.block.enums.ChestType;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.screen.GenericContainerScreenHandler;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;
import net.minecraft.world.World;

public class FarmBot {
   static final int EAT_BELOW = 14;
   static final int KEEP_SEEDS = 64;
   static final double CHEST_REACH = 3.5;
   static final double PRICE = 0.88;
   static final int ACTION_DELAY = 6;
   static final int DEPOSIT_DELAY = 8;
   static final double REACH = 4.0;
   static final float ROT_YAW = 16.0F;
   static final float ROT_PITCH = 11.0F;
   static final float ROT_EASE = 0.3F;
   static final float ROT_INERTIA = 0.5F;
   static final Set<Item> BAD_FOOD = Set.of(
      Items.ROTTEN_FLESH, Items.SPIDER_EYE, Items.PUFFERFISH, Items.POISONOUS_POTATO,
      Items.CHICKEN, Items.SUSPICIOUS_STEW, Items.CHORUS_FRUIT,
      Items.GOLDEN_APPLE, Items.ENCHANTED_GOLDEN_APPLE);
   static final Random rnd = new Random();
   static KeyBinding guiKey;
   static FarmBot.State state = FarmBot.State.IDLE;
   static FarmBot.Mode mode = FarmBot.Mode.BOTH;
   static boolean running = false;
   static final BlockPos[] points = new BlockPos[4];
   static BlockPos chestPos;
   static long runTicks = 0L;
   static int harvested = 0;
   static int planted = 0;
   static int deposits = 0;
   static BlockPos pendingBreak;
   static BlockPos pendingPlant;
   static BlockPos target;
   static int targetTicks;
   static int tickCounter;
   static int cooldown;
   static int alignTicks;
   static int chestAlign;
   static final Map<BlockPos, Integer> blacklist = new HashMap<>();
   static boolean eating;
   static boolean warnedFood;
   static boolean warnedChest;
   static int chestTicks;
   static int depositTicks;
   static int depositIdle;
   static int depositCooldown;
   static int chestFails;
   static final Set<Integer> tried = new HashSet<>();
   static float yawDev;
   static float pitchDev;
   static float yawVel;
   static float pitchVel;
   static Vec3d aimPoint;
   static BlockPos aimFor;
   static int aimMisses;
   static int aimedTicks;
   static int noAim;
   static int rejects;
   static boolean warnedReject;

   public static void init() {
      guiKey = KeyBindingHelper.registerKeyBinding(new KeyBinding("key.farmbot.gui", InputUtil.Type.KEYSYM, 86, "key.categories.misc"));
      ClientTickEvents.END_CLIENT_TICK.register(FarmBot::tick);
      ClientCommandRegistrationCallback.EVENT.register((ClientCommandRegistrationCallback)(dispatcher, registryAccess) -> register(dispatcher));
   }

   static void register(CommandDispatcher<FabricClientCommandSource> d) {
      d.register(
         (LiteralArgumentBuilder)ClientCommandManager.literal("set")
            .then(ClientCommandManager.argument("nr", IntegerArgumentType.integer(1, 4)).executes(c -> {
               int nr = IntegerArgumentType.getInteger(c, "nr");
               points[nr - 1] = lookPos(true);
               msg("Punkt " + nr + ": " + points[nr - 1].toShortString() + " (" + pointCount() + "/4)");
               return 1;
            }))
      );
      d.register((LiteralArgumentBuilder)ClientCommandManager.literal("seed").executes(c -> {
         begin(FarmBot.Mode.PLANT);
         return 1;
      }));
      d.register((LiteralArgumentBuilder)ClientCommandManager.literal("plug").executes(c -> {
         begin(FarmBot.Mode.HARVEST);
         return 1;
      }));
      d.register(
         (LiteralArgumentBuilder)((LiteralArgumentBuilder)((LiteralArgumentBuilder)((LiteralArgumentBuilder)ClientCommandManager.literal("farmbot")
                     .then(ClientCommandManager.literal("chest").executes(c -> {
                        MinecraftClient mc = MinecraftClient.getInstance();
                        if (mc.crosshairTarget instanceof BlockHitResult bhr && bhr.getType() == HitResult.Type.BLOCK) {
                           BlockPos q = bhr.getBlockPos();
                           BlockState st = mc.world.getBlockState(q);
                           if (st.getBlock() instanceof ChestBlock) {
                              chestPos = q.toImmutable();
                              boolean dbl = st.get(ChestBlock.CHEST_TYPE) != ChestType.SINGLE;
                              msg((dbl ? "Podwójna skrzynia" : "Skrzynia") + " ustawiona: " + chestPos.toShortString());
                              return 1;
                           }

                           if (st.getBlock() instanceof BarrelBlock) {
                              chestPos = q.toImmutable();
                              msg("Beczka ustawiona: " + chestPos.toShortString());
                              return 1;
                           }
                        }

                        msg("Patrz bezpośrednio na skrzynię (lub beczkę) i wpisz komendę ponownie.");
                        return 0;
                     })))
                  .then(ClientCommandManager.literal("start").executes(c -> {
                     begin(FarmBot.Mode.BOTH);
                     return 1;
                  })))
               .then(ClientCommandManager.literal("stop").executes(c -> {
                  stop("FarmBot STOP");
                  return 1;
               })))
            .then(ClientCommandManager.literal("status").executes(c -> {
               msg("Stan: " + state + " (" + mode + "), punkty pola: " + pointCount() + "/4, skrzynia=" + chestPos);
               return 1;
            }))
      );
   }

   static void begin(FarmBot.Mode m) {
      if (pointCount() < 2) {
         msg("Najpierw zaznacz pole: /set 1, /set 2, /set 3, /set 4 (min. 2 punkty).");
      } else {
         if (chestPos == null) {
            msg("Uwaga: brak skrzyni (/farmbot chest) - nie będę odkładać rzeczy.");
         }

         mode = m;
         running = true;
         state = FarmBot.State.FARM;
         target = null;
         eating = false;
         warnedFood = false;
         warnedChest = false;
         cooldown = 0;
         pendingBreak = null;
         pendingPlant = null;
         aimPoint = null;
         aimFor = null;
         aimMisses = 0;
         aimedTicks = 0;
         noAim = 0;
         rejects = 0;
         warnedReject = false;
         yawVel = 0.0F;
         pitchVel = 0.0F;
         msg("FarmBot START (" + m + ")");
      }
   }

   static void resetStats() {
      runTicks = 0L;
      harvested = 0;
      planted = 0;
      deposits = 0;
   }

   static int pointCount() {
      int n = 0;

      for (BlockPos q : points) {
         if (q != null) {
            n++;
         }
      }

      return n;
   }

   static BlockPos lookPos(boolean cropLevel) {
      MinecraftClient mc;
      BlockPos pos;
      label18: {
         mc = MinecraftClient.getInstance();
         if (mc.crosshairTarget instanceof BlockHitResult bhr && bhr.getType() == HitResult.Type.BLOCK) {
            pos = bhr.getBlockPos();
            break label18;
         }

         pos = mc.player.getBlockPos().down();
      }

      if (cropLevel && mc.world.getBlockState(pos).isOf(Blocks.FARMLAND)) {
         pos = pos.up();
      }

      return pos.toImmutable();
   }

   static void msg(String s) {
      MinecraftClient mc = MinecraftClient.getInstance();
      if (mc.player != null) {
         mc.player.sendMessage(Text.literal("[FarmBot] " + s), false);
      }
   }

   static void stop(String why) {
      running = false;
      state = FarmBot.State.IDLE;
      target = null;
      eating = false;
      releaseKeys(MinecraftClient.getInstance());
      if (why != null) {
         msg(why);
      }
   }

   static void tick(MinecraftClient mc) {
      while (guiKey.wasPressed()) {
         if (mc.currentScreen == null && mc.player != null) {
            mc.setScreen(new FarmBotScreen());
         }
      }

      if (running) {
         ClientPlayerEntity p = mc.player;
         if (p == null || mc.world == null || mc.interactionManager == null) {
            running = false;
            state = FarmBot.State.IDLE;
         } else if (p.isDead()) {
            stop("Zginąłeś - FarmBot zatrzymany.");
         } else {
            tickCounter++;
            if (cooldown > 0) {
               cooldown--;
            }

            if (state == FarmBot.State.DEPOSIT) {
               runTicks++;
               deposit(mc, p);
            } else if (mc.currentScreen != null) {
               releaseKeys(mc);
            } else {
               runTicks++;
               if (!handleEating(mc, p)) {
                  if (state == FarmBot.State.FARM && chestPos != null && freeSlots(p) == 0) {
                     state = FarmBot.State.TO_CHEST;
                     chestTicks = 0;
                     chestAlign = 0;
                     target = null;
                     msg("Ekwipunek pełny - idę do skrzyni.");
                  } else if (state == FarmBot.State.FARM && chestPos == null && freeSlots(p) == 0 && !warnedChest) {
                     warnedChest = true;
                     msg("Ekwipunek pełny, a nie ustawiono skrzyni!");
                  }

                  if (state == FarmBot.State.TO_CHEST) {
                     goToChest(mc, p);
                  } else {
                     farm(mc, p);
                  }
               }
            }
         }
      }
   }

   static void farm(MinecraftClient mc, ClientPlayerEntity p) {
      World w = mc.world;
      if (cooldown == 0) {
         if (pendingBreak != null) {
            if (w.getBlockState(pendingBreak).isAir()) {
               harvested++;
               rejects = Math.max(0, rejects - 1);
            } else {
               blacklist.put(pendingBreak, tickCounter + 80);
               rejects++;
            }

            pendingBreak = null;
         }

         if (pendingPlant != null) {
            if (w.getBlockState(pendingPlant).isOf(Blocks.WHEAT)) {
               planted++;
               rejects = Math.max(0, rejects - 1);
            } else {
               // serwer cofnął sadzenie - nie próbuj od razu w to samo miejsce i zwolnij
               blacklist.put(pendingPlant, tickCounter + 80);
               rejects++;
            }

            pendingPlant = null;
         }

         if (rejects >= 5 && !warnedReject) {
            warnedReject = true;
            msg("Serwer często cofa akcje - FarmBot automatycznie zwalnia.");
         }
      }

      if (target != null) {
         Integer ban = blacklist.get(target);
         if (ban != null && ban > tickCounter) {
            target = null;
         }
      }

      boolean seeds = mode.plant && countSeeds(p) > 0;
      if (target != null && !isWork(w, target, seeds)) {
         target = null;
      }

      if (target == null && tickCounter % 4 == 0) {
         target = findTarget(mc, p, seeds);
         targetTicks = 0;
      }

      if (target == null) {
         releaseKeys(mc);
      } else {
         Vec3d c = Vec3d.ofCenter(target);
         double dx = c.x - p.getX();
         double dz = c.z - p.getZ();
         double horiz = Math.sqrt(dx * dx + dz * dz);
         if (!(horiz > 1.2) && !(Math.abs(c.y - p.getY()) > 3.0)) {
            releaseKeys(mc);
            boolean harvest = w.getBlockState(target).isOf(Blocks.WHEAT);
            BlockPos aimBlock = harvest ? target : target.down();

            // punkt celowania z czystą linią widzenia (nigdy "przez" inny blok)
            if (aimPoint == null || !target.equals(aimFor) || aimMisses > 6 || !aimOk(w, p, aimBlock, harvest, aimPoint)) {
               aimPoint = pickAim(w, p, aimBlock, harvest);
               aimFor = target.toImmutable();
               aimMisses = 0;
               aimedTicks = 0;
               if (aimPoint == null) {
                  if (++noAim > 15) {
                     blacklist.put(target.toImmutable(), tickCounter + 200);
                     target = null;
                     noAim = 0;
                  }

                  return;
               }
            }

            noAim = 0;
            smoothLook(mc, p, aimPoint);
            float tol = Math.max(1.5F, gcd(mc) * 2.5F);
            if (yawDev > tol || pitchDev > tol) {
               aimedTicks = 0;
               return;
            }

            if (++aimedTicks < 2) {
               return;
            }

            if (cooldown > 0) {
               return;
            }

            if (!harvest && !equipSeeds(mc, p)) {
               return;
            }

            if (cooldown > 0) {
               return;
            }

            // działamy WYŁĄCZNIE na to, na co naprawdę wskazuje celownik po obrocie
            HitResult hr = p.raycast(REACH, 1.0F, false);
            if (!(hr instanceof BlockHitResult hit)
               || hit.getType() != HitResult.Type.BLOCK
               || !hit.getBlockPos().equals(aimBlock)
               || !harvest && hit.getSide() != Direction.UP) {
               aimMisses++;
               return;
            }

            if (harvest) {
               mc.interactionManager.attackBlock(target, hit.getSide());
               p.swingHand(Hand.MAIN_HAND);
               pendingBreak = target;
            } else {
               ActionResult r = mc.interactionManager.interactBlock(p, Hand.MAIN_HAND, hit);
               if (r.isAccepted()) {
                  p.swingHand(Hand.MAIN_HAND);
               }

               pendingPlant = target;
            }

            cooldown = ACTION_DELAY + rnd.nextInt(4) + Math.min(rejects * 3, 18);
            aimedTicks = 0;
         } else {
            walkTo(mc, p, c);
            if (++targetTicks > 200) {
               blacklist.put(target, tickCounter + 600);
               target = null;
            }
         }
      }
   }

   static boolean isWork(World w, BlockPos q, boolean seeds) {
      BlockState s = w.getBlockState(q);
      return mode.harvest && s.getBlock() instanceof CropBlock cb && s.isOf(Blocks.WHEAT) && cb.isMature(s)
         ? true
         : seeds && s.isAir() && w.getBlockState(q.down()).isOf(Blocks.FARMLAND);
   }

   static BlockPos findTarget(MinecraftClient mc, ClientPlayerEntity p, boolean seeds) {
      int x1 = Integer.MAX_VALUE;
      int y1 = Integer.MAX_VALUE;
      int z1 = Integer.MAX_VALUE;
      int x2 = Integer.MIN_VALUE;
      int y2 = Integer.MIN_VALUE;
      int z2 = Integer.MIN_VALUE;

      for (BlockPos q : points) {
         if (q != null) {
            x1 = Math.min(x1, q.getX());
            y1 = Math.min(y1, q.getY());
            z1 = Math.min(z1, q.getZ());
            x2 = Math.max(x2, q.getX());
            y2 = Math.max(y2, q.getY());
            z2 = Math.max(z2, q.getZ());
         }
      }

      BlockPos min = new BlockPos(x1, y1, z1);
      BlockPos max = new BlockPos(x2, y2, z2);
      BlockPos best = null;
      double bd = Double.MAX_VALUE;

      for (BlockPos qx : BlockPos.iterate(min, max)) {
         Integer ban = blacklist.get(qx);
         if ((ban == null || ban <= tickCounter) && isWork(mc.world, qx, seeds)) {
            double dx = (double)qx.getX() + 0.5 - p.getX();
            double dy = (double)qx.getY() - p.getY();
            double dz = (double)qx.getZ() + 0.5 - p.getZ();
            double d = dx * dx + dy * dy * 4.0 + dz * dz;
            if (d < bd) {
               bd = d;
               best = qx.toImmutable();
            }
         }
      }

      return best;
   }

   static boolean handleEating(MinecraftClient mc, ClientPlayerEntity p) {
      int food = p.getHungerManager().getFoodLevel();
      if (!eating) {
         if (food > 14) {
            return false;
         }

         if (findFood(p) < 0) {
            if (!warnedFood) {
               warnedFood = true;
               msg("Brak jedzenia w ekwipunku!");
            }

            return false;
         }

         eating = true;
      }

      if (food >= 20) {
         eating = false;
         mc.options.useKey.setPressed(false);
         return false;
      } else {
         if (!p.isUsingItem()) {
            int slot = findFood(p);
            if (slot < 0) {
               eating = false;
               mc.options.useKey.setPressed(false);
               return false;
            }

            p.getInventory().setSelectedSlot(toHotbar(mc, p, slot));
         }

         mc.options.forwardKey.setPressed(false);
         mc.options.jumpKey.setPressed(false);
         mc.options.useKey.setPressed(true);
         warnedFood = false;
         return true;
      }
   }

   static int findFood(ClientPlayerEntity p) {
      for (int i = 0; i < 36; i++) {
         ItemStack st = p.getInventory().getStack(i);
         if (!st.isEmpty() && st.contains(DataComponentTypes.FOOD) && !BAD_FOOD.contains(st.getItem())) {
            return i;
         }
      }

      return -1;
   }

   static boolean isChestPart(World w, BlockPos q) {
      if (q.equals(chestPos)) {
         return true;
      } else {
         BlockState a = w.getBlockState(q);
         BlockState b = w.getBlockState(chestPos);
         return a.getBlock() instanceof ChestBlock && b.getBlock() instanceof ChestBlock
            ? q.getY() == chestPos.getY()
               && Math.abs(q.getX() - chestPos.getX()) + Math.abs(q.getZ() - chestPos.getZ()) == 1
               && a.get(ChestBlock.CHEST_TYPE) != ChestType.SINGLE
            : false;
      }
   }

   static void goToChest(MinecraftClient mc, ClientPlayerEntity p) {
      Vec3d c = Vec3d.ofCenter(chestPos);
      if (p.getEyePos().squaredDistanceTo(c) > 12.25) {
         walkTo(mc, p, c);
         if (++chestTicks > 1200) {
            stop("Nie mogę dojść do skrzyni - zatrzymuję bota.");
         }
      } else {
         releaseKeys(mc);
         smoothLook(mc, p, c);
         if (!(yawDev > 4.0F) && !(pitchDev > 4.0F)) {
            if (cooldown <= 0) {
               BlockHitResult hit = null;
               if (mc.crosshairTarget instanceof BlockHitResult bhr && bhr.getType() == HitResult.Type.BLOCK && isChestPart(mc.world, bhr.getBlockPos())) {
                  hit = bhr;
               }

               if (hit == null) {
                  if (++chestAlign > 40) {
                     stop("Nie mogę otworzyć skrzyni - coś ją zasłania.");
                  }
               } else {
                  chestAlign = 0;
                  mc.interactionManager.interactBlock(p, Hand.MAIN_HAND, hit);
                  p.swingHand(Hand.MAIN_HAND);
                  state = FarmBot.State.DEPOSIT;
                  depositTicks = 0;
                  depositIdle = 0;
                  depositCooldown = 0;
                  tried.clear();
               }
            }
         }
      }
   }

   static void deposit(MinecraftClient mc, ClientPlayerEntity p) {
      depositTicks++;
      if (!(p.currentScreenHandler instanceof GenericContainerScreenHandler h)) {
         if (depositTicks > 40) {
            if (++chestFails > 3) {
               stop("Nie udało się otworzyć skrzyni.");
               return;
            }

            state = FarmBot.State.TO_CHEST;
            chestTicks = 0;
            chestAlign = 0;
         }
      } else if (depositTicks >= 12) {
         if (depositCooldown > 0) {
            depositCooldown--;
         } else {
            int containerSize = h.slots.size() - 36;
            int seedsKept = 0;

            for (int s = containerSize; s < h.slots.size(); s++) {
               ItemStack st = h.getSlot(s).getStack();
               if (!st.isEmpty()) {
                  if (st.isOf(Items.WHEAT_SEEDS) && seedsKept < 64) {
                     seedsKept += st.getCount();
                  } else if ((!st.contains(DataComponentTypes.FOOD) || BAD_FOOD.contains(st.getItem())) && !st.isDamageable() && !tried.contains(s)) {
                     tried.add(s);
                     mc.interactionManager.clickSlot(h.syncId, s, 0, SlotActionType.QUICK_MOVE, p);
                     depositIdle = 0;
                     depositCooldown = 8 + rnd.nextInt(5);
                     return;
                  }
               }
            }

            if (++depositIdle >= 5) {
               p.closeHandledScreen();
               chestFails = 0;
               if (freeSlots(p) == 0) {
                  stop("Skrzynia jest pełna - zatrzymuję bota.");
               } else {
                  deposits++;
                  state = FarmBot.State.FARM;
                  target = null;
                  cooldown = 10;
                  msg("Odłożono rzeczy, wracam do pracy.");
               }
            }
         }
      }
   }

   static int freeSlots(ClientPlayerEntity p) {
      int n = 0;

      for (int i = 0; i < 36; i++) {
         if (p.getInventory().getStack(i).isEmpty()) {
            n++;
         }
      }

      return n;
   }

   static int countSeeds(ClientPlayerEntity p) {
      int n = 0;

      for (int i = 0; i < 36; i++) {
         ItemStack st = p.getInventory().getStack(i);
         if (st.isOf(Items.WHEAT_SEEDS)) {
            n += st.getCount();
         }
      }

      return n;
   }

   static boolean equipSeeds(MinecraftClient mc, ClientPlayerEntity p) {
      if (p.getMainHandStack().isOf(Items.WHEAT_SEEDS)) {
         return true;
      } else {
         for (int i = 0; i < 36; i++) {
            if (p.getInventory().getStack(i).isOf(Items.WHEAT_SEEDS)) {
               p.getInventory().setSelectedSlot(toHotbar(mc, p, i));
               return p.getMainHandStack().isOf(Items.WHEAT_SEEDS);
            }
         }

         return false;
      }
   }

   static int toHotbar(MinecraftClient mc, ClientPlayerEntity p, int invIndex) {
      if (invIndex < 9) {
         return invIndex;
      } else {
         mc.interactionManager.clickSlot(p.playerScreenHandler.syncId, invIndex, 8, SlotActionType.SWAP, p);
         cooldown = Math.max(cooldown, 5);
         return 8;
      }
   }

   static void walkTo(MinecraftClient mc, ClientPlayerEntity p, Vec3d t) {
      smoothLook(mc, p, t);
      mc.options.forwardKey.setPressed(yawDev < 40.0F);
      boolean onFarmland = mc.world.getBlockState(p.getBlockPos().down()).isOf(Blocks.FARMLAND);
      mc.options.jumpKey.setPressed(p.horizontalCollision && p.isOnGround() && !onFarmland);
   }

   static void releaseKeys(MinecraftClient mc) {
      if (mc != null && mc.options != null) {
         mc.options.forwardKey.setPressed(false);
         mc.options.jumpKey.setPressed(false);
         mc.options.useKey.setPressed(false);
      }
   }

   /** Punkt na bloku, do którego jest czysta linia widzenia i który jest w zasięgu. */
   static Vec3d pickAim(World w, ClientPlayerEntity p, BlockPos block, boolean harvest) {
      for (int i = 0; i < 10; i++) {
         double sp = i < 4 ? 0.12 : 0.3;
         double u = (rnd.nextDouble() * 2.0 - 1.0) * sp;
         double v = (rnd.nextDouble() * 2.0 - 1.0) * sp;
         // farmland ma wierzch na 15/16 wysokości bloku (0.9375), nie na 1.0
         Vec3d pt = harvest
            ? new Vec3d(block.getX() + 0.5 + u, block.getY() + 0.2 + rnd.nextDouble() * 0.4, block.getZ() + 0.5 + v)
            : new Vec3d(block.getX() + 0.5 + u, block.getY() + 0.9375, block.getZ() + 0.5 + v);
         if (aimOk(w, p, block, harvest, pt)) {
            return pt;
         }
      }

      return null;
   }

   static boolean aimOk(World w, ClientPlayerEntity p, BlockPos block, boolean harvest, Vec3d pt) {
      Vec3d eye = p.getEyePos();
      if (eye.distanceTo(pt) > REACH - 0.2) {
         return false;
      }

      Vec3d dir = pt.subtract(eye).normalize();
      if (!harvest && dir.y > -0.05) {
         return false;
      }

      BlockHitResult r = w.raycast(
         new RaycastContext(eye, pt.add(dir.multiply(0.3)), RaycastContext.ShapeType.OUTLINE, RaycastContext.FluidHandling.NONE, p)
      );
      if (r.getType() != HitResult.Type.BLOCK || !r.getBlockPos().equals(block)) {
         return false;
      }

      return harvest || r.getSide() == Direction.UP;
   }

   /** Ile stopni daje jedno "oczko" myszy przy aktualnej czułości (jak w vanilla). */
   static float gcd(MinecraftClient mc) {
      double sens = mc.options.getMouseSensitivity().getValue() * 0.6 + 0.2;
      return (float)(sens * sens * sens * 8.0 * 0.15);
   }

   static float snap(float delta, float g) {
      return Math.round(delta / g) * g;
   }

   static float easeStep(float d, float max) {
      float a = Math.abs(d);
      if (a < 0.05F) {
         return 0.0F;
      }

      float s = Math.min(max, a * ROT_EASE + (a > 0.3F ? 0.35F : 0.0F));
      return Math.copySign(s, d);
   }

   /** Naturalny obrót głowy: bezwładność, drżenie ręki, obrót w "oczkach" myszy. Odchyłki w yawDev/pitchDev. */
   static void smoothLook(MinecraftClient mc, ClientPlayerEntity p, Vec3d t) {
      Vec3d eye = p.getEyePos();
      double dx = t.x - eye.x;
      double dy = t.y - eye.y;
      double dz = t.z - eye.z;
      double h = Math.sqrt(dx * dx + dz * dz);
      float ty = (float)(MathHelper.atan2(dz, dx) * 180.0 / Math.PI) - 90.0F;
      float tp = (float)(-(MathHelper.atan2(dy, h) * 180.0 / Math.PI));
      float dYaw = MathHelper.wrapDegrees(ty - p.getYaw());
      float dPitch = tp - p.getPitch();
      yawVel += (easeStep(dYaw, ROT_YAW) - yawVel) * ROT_INERTIA;
      pitchVel += (easeStep(dPitch, ROT_PITCH) - pitchVel) * ROT_INERTIA;
      float sy = yawVel;
      float sp = pitchVel;
      if (Math.abs(dYaw) > 1.0F) {
         sy += (float)(rnd.nextGaussian() * 0.1);
      }

      if (Math.abs(dPitch) > 1.0F) {
         sp += (float)(rnd.nextGaussian() * 0.07);
      }

      if (sy * dYaw < 0.0F) {
         sy = 0.0F;
      }

      if (sp * dPitch < 0.0F) {
         sp = 0.0F;
      }

      if (Math.abs(sy) > Math.abs(dYaw)) {
         sy = dYaw;
      }

      if (Math.abs(sp) > Math.abs(dPitch)) {
         sp = dPitch;
      }

      float g = gcd(mc);
      sy = snap(sy, g);
      sp = snap(sp, g);
      p.setYaw(p.getYaw() + sy);
      p.setPitch(MathHelper.clamp(p.getPitch() + sp, -90.0F, 90.0F));
      yawDev = Math.abs(MathHelper.wrapDegrees(ty - p.getYaw()));
      pitchDev = Math.abs(tp - p.getPitch());
   }

   public static enum Mode {
      BOTH(true, true),
      PLANT(false, true),
      HARVEST(true, false);

      final boolean harvest;
      final boolean plant;

      private Mode(boolean harvest, boolean plant) {
         this.harvest = harvest;
         this.plant = plant;
      }
   }

   static enum State {
      IDLE,
      FARM,
      TO_CHEST,
      DEPOSIT;
   }
}
