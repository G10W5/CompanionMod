package com.example.companionmod.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import org.joml.Quaternionfc;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;

/**
 * Runtime client compatibility adapters across Minecraft 26.1.2 (GLFW + Minecraft.screen + PoseStack.mulPose),
 * 26.2 (GLFW + Gui.screen/setScreen + PoseStack.mulPose), and 26.3 (SDL + Gui.screen/setScreen + PoseStack.rotate).
 */
public final class ClientCompat {
    private ClientCompat() {}

    public static final int MOUSE_LEFT = inputConst("MOUSE_BUTTON_LEFT", 0);
    public static final int MOUSE_RIGHT = inputConst("MOUSE_BUTTON_RIGHT", 1);
    public static final int KEY_V = inputConst("KEY_V", 86);
    public static final int KEY_R = inputConst("KEY_R", 82);
    public static final int KEY_O = inputConst("KEY_O", 79);
    public static final int KEY_BACKSPACE = inputConst("KEY_BACKSPACE", 259);
    public static final int KEY_1 = inputConst("KEY_1", 49);
    public static final int KEY_9 = inputConst("KEY_9", 57);

    private static int inputConst(String fieldName, int fallback) {
        try {
            return InputConstants.class.getField(fieldName).getInt(null);
        } catch (ReflectiveOperationException e) {
            return fallback;
        }
    }

    public static Screen screen(Minecraft mc) {
        if (mc == null) return null;
        try {
            return (Screen) ScreenHandles.GET.invokeExact(mc);
        } catch (Throwable t) {
            throw new IllegalStateException("Failed to read active Screen", t);
        }
    }

    public static void setScreen(Minecraft mc, Screen screen) {
        if (mc == null) return;
        try {
            ScreenHandles.SET.invokeExact(mc, screen);
        } catch (Throwable t) {
            throw new IllegalStateException("Failed to set active Screen", t);
        }
    }

    public static void rotatePose(PoseStack poseStack, Quaternionfc rotation) {
        if (poseStack == null || rotation == null) return;
        try {
            PoseHandles.ROTATE.invokeExact(poseStack, rotation);
        } catch (Throwable t) {
            throw new IllegalStateException("Failed to rotate PoseStack", t);
        }
    }

    /** Creates a keyboard {@link KeyMapping} without referencing {@code InputConstants.Type.KEYSYM/KEYBOARD}. */
    public static KeyMapping newKeyMapping(String name, int keyCode, KeyMapping.Category category) {
        return new KeyMapping(name, keyCode, category);
    }

    public static boolean isLeftClick(int button) {
        return button == MOUSE_LEFT;
    }

    public static boolean isRightClick(int button) {
        return button == MOUSE_RIGHT;
    }

    public static boolean isEscape(KeyEvent event) {
        return event != null && event.isEscape();
    }

    public static boolean isEnter(KeyEvent event) {
        return event != null && event.isConfirmation();
    }

    public static boolean isBackspace(KeyEvent event) {
        return event != null && event.key() == KEY_BACKSPACE;
    }

    /** Returns 0-based quick-select slot index (0..8) for number keys 1..9, or -1 if not a digit key. */
    public static int digitSlotIndex(KeyEvent event) {
        if (event == null) return -1;
        int k = event.key();
        return (k >= KEY_1 && k <= KEY_9) ? (k - KEY_1) : -1;
    }

    private static final class ScreenHandles {
        static final MethodHandle GET;
        static final MethodHandle SET;

        static {
            MethodHandles.Lookup lookup = MethodHandles.publicLookup();
            MethodHandle get = null;
            MethodHandle set = null;
            try {
                // 26.2 / 26.3 moved screen()/setScreen() onto Minecraft.gui
                Field guiField = Minecraft.class.getField("gui");
                Class<?> guiCls = guiField.getType();
                MethodHandle getGui = lookup.unreflectGetter(guiField);
                MethodHandle guiScreen = lookup.findVirtual(guiCls, "screen", MethodType.methodType(Screen.class));
                MethodHandle guiSetScreen = lookup.findVirtual(
                        guiCls, "setScreen", MethodType.methodType(void.class, Screen.class));
                get = MethodHandles.filterArguments(guiScreen, 0, getGui)
                        .asType(MethodType.methodType(Screen.class, Minecraft.class));
                set = MethodHandles.filterArguments(guiSetScreen, 0, getGui)
                        .asType(MethodType.methodType(void.class, Minecraft.class, Screen.class));
            } catch (ReflectiveOperationException ignored) {
                // 26.1.2: Minecraft.screen / Minecraft.setScreen
            }
            if (get == null || set == null) {
                try {
                    Field screenField = Minecraft.class.getField("screen");
                    get = lookup.unreflectGetter(screenField)
                            .asType(MethodType.methodType(Screen.class, Minecraft.class));
                    set = lookup.findVirtual(
                            Minecraft.class, "setScreen", MethodType.methodType(void.class, Screen.class));
                } catch (ReflectiveOperationException e) {
                    throw new IllegalStateException("Unable to bind Minecraft screen handles", e);
                }
            }
            GET = get;
            SET = set;
        }
    }

    private static final class PoseHandles {
        static final MethodHandle ROTATE = resolve();

        private static MethodHandle resolve() {
            MethodHandles.Lookup lookup = MethodHandles.publicLookup();
            try {
                // 26.3 renamed PoseStack.mulPose(Quaternionfc) -> rotate(Quaternionfc)
                return lookup.findVirtual(
                        PoseStack.class, "rotate", MethodType.methodType(void.class, Quaternionfc.class));
            } catch (NoSuchMethodException | IllegalAccessException ignored) {
                // 26.1.2 / 26.2
            }
            try {
                return lookup.findVirtual(
                        PoseStack.class, "mulPose", MethodType.methodType(void.class, Quaternionfc.class));
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException("Unable to bind PoseStack rotation method", e);
            }
        }
    }
}
