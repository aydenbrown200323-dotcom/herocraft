package com.herocraft;

import java.util.*;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.biome.v1.BiomeModifications;
import net.fabricmc.fabric.api.biome.v1.BiomeSelectors;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.itemgroup.v1.FabricItemGroup;
import net.minecraft.block.*;
import net.minecraft.component.DataComponentTypes;
import net.minecraft.component.type.EquippableComponent;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.effect.*;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.*;
import net.minecraft.item.equipment.EquipmentAssetKeys;
import net.minecraft.registry.*;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import net.minecraft.world.gen.GenerationStep;

public class HeroCraft implements ModInitializer {
    record Power(RegistryEntry<StatusEffect> effect, int level) {}
    static final Map<Item, Power[]> SUITS = new HashMap<>();
    static final Map<String, List<Item>> TABS = new LinkedHashMap<>();
    static final Map<UUID, Integer> FORM = new HashMap<>();

    static Identifier id(String n) { return Identifier.of("herocraft", n); }
    static Power p(RegistryEntry<StatusEffect> e, int l) { return new Power(e, l); }

    interface Action { void run(World world, PlayerEntity user, ItemStack stack); }

    static class UseItem extends Item {
        private final Action action;
        UseItem(Settings s, Action a) { super(s); action = a; }
        @Override
        public ActionResult use(World world, PlayerEntity user, Hand hand) {
            action.run(world, user, user.getStackInHand(hand));
            return ActionResult.SUCCESS;
        }
    }

    static Item add(String tab, String name, java.util.function.Function<Item.Settings, Item> factory, Item.Settings settings) {
        RegistryKey<Item> key = RegistryKey.of(RegistryKeys.ITEM, id(name));
        Item item = Registry.register(Registries.ITEM, key, factory.apply(settings.registryKey(key)));
        TABS.computeIfAbsent(tab, t -> new ArrayList<>()).add(item);
        return item;
    }

    static void ore(String name) {
        RegistryKey<Block> key = RegistryKey.of(RegistryKeys.BLOCK, id(name));
        Block block = Registry.register(Registries.BLOCK, key,
            new Block(AbstractBlock.Settings.create().registryKey(key).strength(3f).requiresTool()));
        add("ores", name, s -> new BlockItem(block, s), new Item.Settings().useBlockPrefixedTranslationKey());
        BiomeModifications.addFeature(BiomeSelectors.foundInOverworld(), GenerationStep.Feature.UNDERGROUND_ORES,
            RegistryKey.of(RegistryKeys.PLACED_FEATURE, id(name)));
    }

    static void suit(String name, Power... powers) {
        var asset = RegistryKey.of(EquipmentAssetKeys.REGISTRY_KEY, id(name));
        Item item = add("costumes", name, Item::new, new Item.Settings().maxCount(1)
            .component(DataComponentTypes.EQUIPPABLE, EquippableComponent.builder(EquipmentSlot.CHEST).model(asset).build()));
        SUITS.put(item, powers);
    }

    static void give(PlayerEntity user, int ticks, Power... powers) {
        for (Power pw : powers) user.addStatusEffect(new StatusEffectInstance(pw.effect(), ticks, pw.level()));
    }

    static void syringe(String name, RegistryEntry<StatusEffect> effect, int level) {
        add("syringes", name + "_syringe", s -> new UseItem(s, (world, user, stack) -> {
            if (!world.isClient()) {
                give(user, 20 * 90, p(effect, level));
                stack.decrementUnlessCreative(1, user);
            }
        }), new Item.Settings().maxCount(16));
    }

    static void gadget(String name, int cooldown, Action action) {
        add("equipment", name, s -> new UseItem(s, (world, user, stack) -> {
            action.run(world, user, stack);
            user.getItemCooldownManager().set(stack, cooldown);
        }), new Item.Settings().maxCount(1));
    }

    @Override
    public void onInitialize() {
        ore("nova_ore"); ore("ember_ore"); ore("void_ore");
        for (String n : new String[]{"nova", "ember", "void"}) add("ores", n, Item::new, new Item.Settings());
        add("items", "hero_core", Item::new, new Item.Settings());
        add("items", "empty_syringe", Item::new, new Item.Settings());

        suit("skyline_suit", p(StatusEffects.JUMP_BOOST, 2), p(StatusEffects.SPEED, 1));
        suit("ironclad_suit", p(StatusEffects.RESISTANCE, 1), p(StatusEffects.STRENGTH, 0));
        suit("tidewarden_suit", p(StatusEffects.WATER_BREATHING, 0), p(StatusEffects.DOLPHINS_GRACE, 0));
        suit("nightglass_suit", p(StatusEffects.NIGHT_VISION, 0), p(StatusEffects.INVISIBILITY, 0));
        suit("quickstep_suit", p(StatusEffects.SPEED, 3), p(StatusEffects.HASTE, 1));
        suit("skydancer_suit", p(StatusEffects.SLOW_FALLING, 0), p(StatusEffects.JUMP_BOOST, 1));
        suit("ninja_cinder_suit", p(StatusEffects.FIRE_RESISTANCE, 0), p(StatusEffects.STRENGTH, 1));
        suit("ninja_frost_suit", p(StatusEffects.RESISTANCE, 1), p(StatusEffects.WATER_BREATHING, 0));
        suit("ninja_stone_suit", p(StatusEffects.RESISTANCE, 2));
        suit("ninja_gale_suit", p(StatusEffects.SPEED, 2), p(StatusEffects.SLOW_FALLING, 0));
        suit("ninja_volt_suit", p(StatusEffects.SPEED, 2), p(StatusEffects.HASTE, 1));
        suit("ninja_tide_suit", p(StatusEffects.DOLPHINS_GRACE, 0), p(StatusEffects.REGENERATION, 0));

        syringe("strength", StatusEffects.STRENGTH, 1);
        syringe("speed", StatusEffects.SPEED, 2);
        syringe("healing", StatusEffects.REGENERATION, 1);
        syringe("leap", StatusEffects.JUMP_BOOST, 3);
        syringe("titan", StatusEffects.RESISTANCE, 1);

        gadget("grapple", 30, (world, user, stack) -> {
            if (world.isClient()) {
                Vec3d v = user.getRotationVector().multiply(1.8);
                user.addVelocity(v.x, v.y + 0.3, v.z);
            } else give(user, 80, p(StatusEffects.SLOW_FALLING, 0));
        });
        gadget("smoke", 200, (world, user, stack) -> {
            if (world.isClient()) return;
            for (LivingEntity e : world.getEntitiesByClass(LivingEntity.class, user.getBoundingBox().expand(6), e -> e != user))
                e.addStatusEffect(new StatusEffectInstance(StatusEffects.BLINDNESS, 100, 0));
            give(user, 100, p(StatusEffects.INVISIBILITY, 0));
        });
        gadget("barrier", 600, (world, user, stack) -> {
            if (!world.isClient()) give(user, 160, p(StatusEffects.RESISTANCE, 3), p(StatusEffects.ABSORPTION, 2));
        });

        add("weapons", "star_blade", Item::new, new Item.Settings().sword(ToolMaterial.DIAMOND, 4f, -2.4f));
        add("weapons", "ember_katana", Item::new, new Item.Settings().sword(ToolMaterial.DIAMOND, 5f, -2.4f));
        add("weapons", "void_scythe", Item::new, new Item.Settings().sword(ToolMaterial.DIAMOND, 7f, -2.4f));

        String[] forms = {"Blaze Form", "Titan Form", "Dash Form", "Tide Form"};
        Power[][] powers = {
            {p(StatusEffects.FIRE_RESISTANCE, 0), p(StatusEffects.STRENGTH, 1)},
            {p(StatusEffects.RESISTANCE, 2), p(StatusEffects.STRENGTH, 2), p(StatusEffects.SLOWNESS, 0)},
            {p(StatusEffects.SPEED, 4), p(StatusEffects.JUMP_BOOST, 1)},
            {p(StatusEffects.WATER_BREATHING, 0), p(StatusEffects.DOLPHINS_GRACE, 1)}
        };
        // Sneak + use picks a form, use transforms for 60 seconds
        add("equipment", "morph_dial", s -> new UseItem(s, (world, user, stack) -> {
            if (world.isClient()) return;
            int i = FORM.getOrDefault(user.getUuid(), 0);
            if (user.isSneaking()) {
                i = (i + 1) % forms.length;
                FORM.put(user.getUuid(), i);
                user.sendMessage(Text.literal("Selected: " + forms[i]), true);
            } else {
                for (Power[] set : powers) for (Power pw : set) user.removeStatusEffect(pw.effect());
                give(user, 20 * 60, powers[i]);
                user.getItemCooldownManager().set(stack, 20 * 90);
                user.sendMessage(Text.literal("Morphed: " + forms[i]), true);
            }
        }), new Item.Settings().maxCount(1));

        TABS.forEach((tab, items) -> Registry.register(Registries.ITEM_GROUP, id(tab), FabricItemGroup.builder()
            .icon(() -> new ItemStack(items.get(0)))
            .displayName(Text.translatable("itemGroup.herocraft." + tab))
            .entries((context, entries) -> items.forEach(entries::add))
            .build()));

        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (server.getTicks() % 20 != 0) return;
            for (ServerPlayerEntity player : server.getPlayerManager().getPlayerList()) {
                Power[] worn = SUITS.get(player.getEquippedStack(EquipmentSlot.CHEST).getItem());
                if (worn != null) give(player, 320, worn);
            }
        });
    }
}
