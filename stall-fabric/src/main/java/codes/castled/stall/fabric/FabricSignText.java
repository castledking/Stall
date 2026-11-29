package codes.castled.stall.fabric;

import net.minecraft.network.chat.Component;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.entity.SignText;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;

/** Reads stored text and encodes packet-only signs across the 26.3 switch from arrays to lists. */
final class FabricSignText
{
    private static final FabricSignText API = resolve();
    private final Field front;
    private final Field back;
    private final Method getMessages;
    private final Constructor<SignText> text;
    private final boolean array;

    private FabricSignText(Class<?> messages) throws ReflectiveOperationException
    {
        this.front = SignBlockEntity.class.getDeclaredField("frontText");
        this.back = SignBlockEntity.class.getDeclaredField("backText");
        this.front.setAccessible(true);
        this.back.setAccessible(true);
        this.getMessages = SignText.class.getMethod("getMessages", boolean.class);
        this.text = SignText.class.getConstructor(messages, messages, DyeColor.class, boolean.class);
        this.array = messages.isArray();
    }

    private static FabricSignText resolve()
    {
        try
        {
            Class<?> messages = SignText.class.getMethod("getMessages", boolean.class).getReturnType();
            return new FabricSignText(messages);
        }
        catch (ReflectiveOperationException failure)
        {
            throw new IllegalStateException("Could not resolve sign text", failure);
        }
    }

    static String header(SignBlockEntity sign)
    {
        try
        {
            Object lines = API.getMessages.invoke(API.front.get(sign), false);
            Component line = lines instanceof Component[] array ? array[0] : (Component) ((List<?>) lines).getFirst();
            return line.getString();
        }
        catch (ReflectiveOperationException failure)
        {
            throw new IllegalStateException("Could not read sign text", failure);
        }
    }

    /** A packet snapshot has no world. The regular setter would send a world block update. */
    static void write(SignBlockEntity sign, List<Component> lines)
    {
        if (sign.getLevel() != null) throw new IllegalArgumentException("Expected a detached sign snapshot");
        try
        {
            Object messages = API.array ? lines.toArray(Component[]::new) : lines;
            SignText text = API.text.newInstance(messages, messages, DyeColor.BLACK, false);
            API.front.set(sign, text);
            API.back.set(sign, text);
        }
        catch (ReflectiveOperationException failure)
        {
            throw new IllegalStateException("Could not write sign text", failure);
        }
    }
}
