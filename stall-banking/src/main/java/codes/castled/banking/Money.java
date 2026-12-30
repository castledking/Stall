package codes.castled.banking;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.OptionalLong;
import java.util.regex.Pattern;

/** Reads and writes amounts of money, which are always whole cents. */
public record Money(String currency)
{
    private static final Pattern GROUPED = Pattern.compile("\\d{1,3}(,\\d{3})+(\\.\\d{1,2})?");
    private static final Pattern PLAIN = Pattern.compile("\\d{1,15}([.,]\\d{1,2})?|[.,]\\d{1,2}");

    /** Such as {@code $1,250.00}. */
    public String format(long cents)
    {
        return (cents < 0 ? "-" : "") + currency
                + String.format(Locale.ROOT, "%,d.%02d", Math.abs(cents) / 100, Math.abs(cents) % 100);
    }

    /**
     * Reads what a person typed: {@code 2.50}, {@code 2,50}, {@code 1,250}, {@code 5k} or {@code 1.5m}, with or
     * without the currency. Empty if it isn't an amount or has fractions of a cent.
     */
    public OptionalLong parse(String typed)
    {
        String text = typed.strip().toLowerCase(Locale.ROOT).replace(currency.toLowerCase(Locale.ROOT), "").replaceAll("[\\s$€£]", "");
        int thousands = text.endsWith("k") ? 1 : text.endsWith("m") ? 2 : 0;
        if (thousands > 0) text = text.substring(0, text.length() - 1);
        if (GROUPED.matcher(text).matches()) text = text.replace(",", "");
        else if (PLAIN.matcher(text).matches()) text = text.replace(',', '.');
        else return OptionalLong.empty();
        try
        {
            return OptionalLong.of(new BigDecimal(text).movePointRight(2 + 3 * thousands).longValueExact());
        }
        catch (ArithmeticException tooLargeOrFine)
        {
            return OptionalLong.empty();
        }
    }
}
