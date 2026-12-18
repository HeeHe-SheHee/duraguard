package dev.duraguard;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.player.AttackBlockCallback;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.network.packet.s2c.play.SubtitleS2CPacket;
import net.minecraft.network.packet.s2c.play.TitleFadeS2CPacket;
import net.minecraft.network.packet.s2c.play.TitleS2CPacket;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Formatting;
import net.minecraft.world.World;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public class DuraGuard implements ModInitializer {

    // ---- Einstellungen ----
    /** Ab diesem Rest-Anteil (10 %) gibt es die Warnung. */
    static final double WARN_FRACTION = 0.10;
    /** Ab diesem Rest-Anteil (5 %) wird das Abbauen gesperrt. */
    static final double BLOCK_FRACTION = 0.05;
    /** Auch Äxte und Hacken schützen? */
    static final boolean GUARD_AXES = false;
    static final boolean GUARD_HOES = false;
    /** Mindestabstand zwischen zwei Warnungen (Ticks, 20 = 1 Sekunde). */
    static final int WARN_COOLDOWN_TICKS = 40;
    /** Großer Titel nur alle X Ticks (600 = 30 Sekunden). */
    static final int TITLE_COOLDOWN_TICKS = 600;

    private static final Map<UUID, Long> LAST_WARN = new HashMap<>();
    private static final Map<UUID, Long> LAST_TITLE = new HashMap<>();

    @Override
    public void onInitialize() {
        // Läuft auf Client UND Server: FAIL = Abbau startet gar nicht erst.
        AttackBlockCallback.EVENT.register((player, world, hand, pos, direction) -> {
            if (player.isCreative() || player.isSpectator()) return ActionResult.PASS;
            ItemStack stack = player.getStackInHand(hand);
            if (!isGuarded(stack)) return ActionResult.PASS;

            double frac = remainingFraction(stack);
            if (frac <= BLOCK_FRACTION) {
                if (!world.isClient()) notifyPlayer(player, world, stack, true);
                return ActionResult.FAIL;
            }
            if (frac <= WARN_FRACTION && !world.isClient()) {
                notifyPlayer(player, world, stack, false);
            }
            return ActionResult.PASS;
        });

        // Sicherheitsnetz auf dem Server (z. B. Instant-Break-Blöcke).
        PlayerBlockBreakEvents.BEFORE.register((world, player, pos, state, blockEntity) -> {
            if (player.isCreative() || player.isSpectator()) return true;
            ItemStack stack = player.getMainHandStack();
            return !(isGuarded(stack) && remainingFraction(stack) <= BLOCK_FRACTION);
        });
    }

    static boolean isGuarded(ItemStack stack) {
        if (stack.isEmpty() || !stack.isDamageable()) return false;
        return stack.isIn(ItemTags.PICKAXES)
                || stack.isIn(ItemTags.SHOVELS)
                || (GUARD_AXES && stack.isIn(ItemTags.AXES))
                || (GUARD_HOES && stack.isIn(ItemTags.HOES));
    }

    static int remaining(ItemStack stack) {
        return stack.getMaxDamage() - stack.getDamage();
    }

    static double remainingFraction(ItemStack stack) {
        return (double) remaining(stack) / (double) stack.getMaxDamage();
    }

    private static void notifyPlayer(PlayerEntity player, World world, ItemStack stack, boolean blocked) {
        if (!(player instanceof ServerPlayerEntity sp)) return;
        long now = world.getTime();
        UUID id = sp.getUuid();

        Long last = LAST_WARN.get(id);
        if (last != null && now - last < WARN_COOLDOWN_TICKS && now >= last) return;
        LAST_WARN.put(id, now);

        int rest = remaining(stack);
        int percent = (int) Math.round(remainingFraction(stack) * 100.0);
        String info = rest + " Haltbarkeit übrig (" + percent + "%)";

        // Warnung über der Hotbar
        Text bar = blocked
                ? Text.literal("⛔ Werkzeug gesperrt! " + info).formatted(Formatting.DARK_RED, Formatting.BOLD)
                : Text.literal("⚠ ACHTUNG: " + info).formatted(Formatting.RED, Formatting.BOLD);
        sp.sendMessage(bar, true);

        // Sound
        world.playSound(null, sp.getBlockPos(), SoundEvents.BLOCK_ANVIL_LAND, SoundCategory.PLAYERS,
                0.5f, blocked ? 0.6f : 1.2f);

        // Fetter Titel (nicht bei jedem Schlag, sonst nervt es)
        Long lastTitle = LAST_TITLE.get(id);
        if (lastTitle == null || now < lastTitle || now - lastTitle >= TITLE_COOLDOWN_TICKS) {
            LAST_TITLE.put(id, now);
            Text title = blocked
                    ? Text.literal("WERKZEUG GESPERRT").formatted(Formatting.DARK_RED, Formatting.BOLD)
                    : Text.literal("⚠ HALTBARKEIT NIEDRIG ⚠").formatted(Formatting.RED, Formatting.BOLD);
            Text sub = Text.literal(stack.getName().getString() + ": " + info).formatted(Formatting.YELLOW);
            sp.networkHandler.sendPacket(new TitleFadeS2CPacket(5, 40, 10));
            sp.networkHandler.sendPacket(new SubtitleS2CPacket(sub));
            sp.networkHandler.sendPacket(new TitleS2CPacket(title));
        }
    }
}
