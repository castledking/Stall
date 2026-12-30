package codes.castled.banking;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class MoneyTest
{
    private final Money money = new Money("$");

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "2.50|250", "$2.50|250", " $ 2.5 |250", "2,50|250", "3|300", ".5|50", "0|0", "1,250|125000", "1,250.75|125075",
        "1,000,000|100000000", "5k|500000", "1.5m|150000000", "0.01|1", "1250.5|125050"})
    void readsWhatPeopleType(String typed, long cents)
    {
        assertEquals(cents, money.parse(typed).orElseThrow());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "free", "-5", "2.505", "1,25,0", "1.2.3", "1e9", "k", "$", "99999999999999999999", "5 diamonds"})
    void refusesAnythingElse(String typed)
    {
        assertTrue(money.parse(typed).isEmpty(), typed);
    }

    @Test
    void writesWholeCentsWithThousands()
    {
        assertEquals("$0.05", money.format(5));
        assertEquals("$1,250.00", money.format(125000));
        assertEquals("€3.10", new Money("€").format(310));
    }

    @Test
    void readsBackWhatItWrote()
    {
        for (String currency : new String[]{"$", "€", "coins ", "Kr"})
        {
            var other = new Money(currency);
            for (long cents : new long[]{0, 1, 99, 100, 123456789, 100000000000L})
            {
                assertEquals(cents, other.parse(other.format(cents)).orElseThrow(), other.format(cents));
            }
        }
    }
}
