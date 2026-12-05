package com.example.companionmod.compat;

import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.flag.FeatureFlagSet;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.util.function.BiFunction;

/**
 * Runtime compatibility adapters shared by server and client across Minecraft 26.1.2, 26.2, and 26.3.
 * Must NEVER import any {@code net.minecraft.client.*} or {@code com.mojang.blaze3d.*} classes.
 */
public final class McCompat {
    private McCompat() {}

    /** Same data-driven tag on 26.1.2, 26.2 (where {@code BlockTags.SAPLINGS} field was omitted), and 26.3. */
    public static final TagKey<Block> SAPLINGS_TAG =
            TagKey.create(Registries.BLOCK, Identifier.fromNamespaceAndPath("minecraft", "saplings"));

    /**
     * Looks up a vanilla item id at runtime instead of binding to {@code Items.*} static fields
     * that switched to {@code ColorCollection} in 26.2+.
     */
    public static Item itemOr(String vanillaPath, Item fallback) {
        return BuiltInRegistries.ITEM
                .getOptional(Identifier.fromNamespaceAndPath("minecraft", vanillaPath))
                .orElse(fallback);
    }

    public static void swing(LivingEntity entity, InteractionHand hand) {
        swing(entity, hand, false);
    }

    public static void swing(LivingEntity entity, InteractionHand hand, boolean updateSelf) {
        if (entity == null || hand == null) return;
        MethodHandle h = SwingHolder.HANDLE;
        if (h == null) return;
        try {
            h.invokeExact(entity, hand, updateSelf);
        } catch (Throwable t) {
            throw new IllegalStateException("Failed to invoke LivingEntity.swing", t);
        }
    }

    /**
     * Advances {@link LivingEntity}'s legacy swing timer on 26.1.2 and 26.2. On 26.3 {@code LivingEntity.tick()}
     * advances {@code swingState} natively and {@code updateSwingTime()} no longer exists, so this is a no-op.
     */
    public static void updateSwingTime(LivingEntity entity) {
        if (entity == null) return;
        MethodHandle h = SwingTimeHolder.HANDLE;
        if (h == null) return;
        try {
            h.invokeExact(entity);
        } catch (Throwable t) {
            throw new IllegalStateException("Failed to invoke LivingEntity.updateSwingTime", t);
        }
    }

    public static void startSleeping(LivingEntity entity, BlockPos bedPos) {
        if (entity == null || bedPos == null) return;
        MethodHandle h = StartSleepingHolder.HANDLE;
        if (h == null) return;
        try {
            h.invokeExact(entity, bedPos);
        } catch (Throwable t) {
            throw new IllegalStateException("Failed to invoke LivingEntity.startSleeping", t);
        }
    }

    public static boolean isFurnaceFuel(ServerLevel level, ItemStack stack) {
        if (level == null || stack == null || stack.isEmpty()) return false;
        MethodHandle h = FuelHolder.IS_FUEL;
        if (h != null) {
            try {
                return (boolean) h.invokeExact(level, stack);
            } catch (Throwable t) {
                throw new IllegalStateException("Failed to invoke FuelValues.isFuel", t);
            }
        }
        DataComponentType<?> cookingFuel = FuelHolder.COOKING_FUEL;
        return cookingFuel != null && stack.has(cookingFuel);
    }

    /**
     * Instantiates {@link MenuType} without compile-time Architectury AW ({@code MenuType(MenuSupplier, FeatureFlagSet)}
     * and {@code MenuSupplier} are widened at runtime by Fabric API and NeoForge).
     */
    @SuppressWarnings("unchecked")
    public static <T extends AbstractContainerMenu> MenuType<T> newMenuType(
            BiFunction<Integer, Inventory, T> factory, FeatureFlagSet flags) {
        try {
            Class<?> supplierCls = Class.forName("net.minecraft.world.inventory.MenuType$MenuSupplier");
            Object supplier = Proxy.newProxyInstance(
                    MenuType.class.getClassLoader(),
                    new Class<?>[]{supplierCls},
                    (proxy, method, args) -> {
                        if ("create".equals(method.getName()) && args != null && args.length == 2) {
                            return factory.apply((Integer) args[0], (Inventory) args[1]);
                        }
                        return switch (method.getName()) {
                            case "toString" -> "CompanionMenuSupplier";
                            case "hashCode" -> System.identityHashCode(proxy);
                            case "equals" -> proxy == args[0];
                            default -> null;
                        };
                    });
            Constructor<?> ctor = MenuType.class.getDeclaredConstructor(supplierCls, FeatureFlagSet.class);
            if (!Modifier.isPublic(ctor.getModifiers())) ctor.setAccessible(true);
            return (MenuType<T>) ctor.newInstance(supplier, flags);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Unable to instantiate MenuType", e);
        }
    }

    private static final class SwingHolder {
        static final MethodHandle HANDLE = resolve();

        private static MethodHandle resolve() {
            MethodHandles.Lookup lookup = MethodHandles.publicLookup();
            try {
                return lookup.findVirtual(
                        LivingEntity.class,
                        "swing",
                        MethodType.methodType(void.class, InteractionHand.class, boolean.class));
            } catch (NoSuchMethodException | IllegalAccessException ignored) {
                // 26.3: public boolean swing(InteractionHand, SwingAnimation, boolean)
            }
            try {
                Class<?> animCls = Class.forName("net.minecraft.world.item.component.SwingAnimation");
                Object defaultAnim = animCls.getField("DEFAULT").get(null);
                MethodHandle mh = lookup.findVirtual(
                        LivingEntity.class,
                        "swing",
                        MethodType.methodType(boolean.class, InteractionHand.class, animCls, boolean.class));
                return MethodHandles.insertArguments(mh, 2, defaultAnim)
                        .asType(MethodType.methodType(void.class, LivingEntity.class, InteractionHand.class, boolean.class));
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("Unable to bind LivingEntity.swing", e);
            }
        }
    }

    private static final class SwingTimeHolder {
        static final MethodHandle HANDLE = resolve();

        private static MethodHandle resolve() {
            try {
                Method m = LivingEntity.class.getDeclaredMethod("updateSwingTime");
                m.setAccessible(true);
                return MethodHandles.lookup().unreflect(m)
                        .asType(MethodType.methodType(void.class, LivingEntity.class));
            } catch (NoSuchMethodException e) {
                return null; // 26.3 ticks SwingState inside LivingEntity.tick()
            } catch (ReflectiveOperationException | SecurityException e) {
                throw new IllegalStateException("Unable to bind LivingEntity.updateSwingTime", e);
            }
        }
    }

    private static final class StartSleepingHolder {
        static final MethodHandle HANDLE = resolve();

        private static MethodHandle resolve() {
            MethodHandles.Lookup lookup = MethodHandles.publicLookup();
            try {
                return lookup.findVirtual(
                        LivingEntity.class,
                        "startSleeping",
                        MethodType.methodType(void.class, BlockPos.class));
            } catch (NoSuchMethodException | IllegalAccessException ignored) {
                // 26.3: public boolean startSleeping(BlockPos)
            }
            try {
                return lookup.findVirtual(
                                LivingEntity.class,
                                "startSleeping",
                                MethodType.methodType(boolean.class, BlockPos.class))
                        .asType(MethodType.methodType(void.class, LivingEntity.class, BlockPos.class));
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("Unable to bind LivingEntity.startSleeping", e);
            }
        }
    }

    private static final class FuelHolder {
        static final MethodHandle IS_FUEL;
        static final DataComponentType<?> COOKING_FUEL;

        static {
            MethodHandle isFuel = null;
            DataComponentType<?> cookingFuel = null;
            try {
                Method fuelValues = ServerLevel.class.getMethod("fuelValues");
                MethodHandle fvHandle = MethodHandles.publicLookup().unreflect(fuelValues);
                Method isFuelMethod = fuelValues.getReturnType().getMethod("isFuel", ItemStack.class);
                MethodHandle ifHandle = MethodHandles.publicLookup().unreflect(isFuelMethod);
                isFuel = MethodHandles.filterArguments(ifHandle, 0, fvHandle)
                        .asType(MethodType.methodType(boolean.class, ServerLevel.class, ItemStack.class));
            } catch (NoSuchMethodException ignored) {
                // 26.3 replaced ServerLevel.fuelValues() with DataComponents.COOKING_FUEL
                try {
                    Field f = DataComponents.class.getField("COOKING_FUEL");
                    cookingFuel = (DataComponentType<?>) f.get(null);
                } catch (ReflectiveOperationException e) {
                    throw new IllegalStateException("Unable to bind DataComponents.COOKING_FUEL", e);
                }
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("Unable to bind FuelValues.isFuel", e);
            }
            IS_FUEL = isFuel;
            COOKING_FUEL = cookingFuel;
        }
    }
}
