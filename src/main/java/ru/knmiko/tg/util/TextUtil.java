package ru.knmiko.tg.util;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;

/** Преобразует §-коды в Component с цветами и стилями. */
public final class TextUtil {

    private TextUtil() {
    }

    public static Component of(String input) {
        return parse(input);
    }

    public static Component parse(String input) {
        if (input == null || input.isEmpty()) return Component.empty();
        MutableComponent root = Component.empty();
        Style style = Style.EMPTY;
        StringBuilder buf = new StringBuilder();

        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            if (c == '§' && i + 1 < input.length()) {
                if (buf.length() > 0) {
                    root.append(Component.literal(buf.toString()).setStyle(style));
                    buf.setLength(0);
                }
                char code = Character.toLowerCase(input.charAt(++i));
                ChatFormatting fmt = ChatFormatting.getByCode(code);
                if (fmt != null) {
                    if (fmt == ChatFormatting.RESET) {
                        style = Style.EMPTY;
                    } else {
                        style = style.applyFormat(fmt);
                    }
                }
            } else {
                buf.append(c);
            }
        }
        if (buf.length() > 0) {
            root.append(Component.literal(buf.toString()).setStyle(style));
        }
        return root;
    }
}
