package codes.castled.stall.fabric;

import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class CommandArgumentsTest
{
    @Test
    void namesLeaveTheAmountForTheNextArgument() throws CommandSyntaxException
    {
        StringReader input = new StringReader("Shop_Owner 12");
        assertEquals("Shop_Owner", CommandArguments.word().parse(input));
        assertEquals(" 12", input.getRemaining());
    }

    @Test
    void amountsKeepBothBounds() throws CommandSyntaxException
    {
        var amount = CommandArguments.integer(1, 6);
        assertEquals(1, amount.parse(new StringReader("1")));
        assertEquals(6, amount.parse(new StringReader("6")));
        assertThrows(CommandSyntaxException.class, () -> amount.parse(new StringReader("0")));
        assertThrows(CommandSyntaxException.class, () -> amount.parse(new StringReader("7")));
    }
}
