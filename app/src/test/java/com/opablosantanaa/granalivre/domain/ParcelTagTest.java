package com.opablosantanaa.granalivre.domain;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class ParcelTagTest {
    private static void assertTag(String text, int number, int total, String base) {
        ParcelTag tag = ParcelTag.parse(text);
        assertEquals(number, tag.number);
        assertEquals(total, tag.total);
        assertEquals(base, tag.base);
    }

    @Test
    public void readsNumberAndTotalAtTheEnd() {
        assertTag("MAGLU PS5 SONY 5/12", 5, 12, "MAGLU PS5 SONY");
        assertEquals(8, ParcelTag.parse("MAGLU PS5 SONY 5/12").remaining());
        assertTag("Amazon - Parcela 3/10", 3, 10, "Amazon");
        assertTag("LOJA X PARC 02/06", 2, 6, "LOJA X");
        assertTag("Notebook (1/12)", 1, 12, "Notebook");
        assertTag("Geladeira 4 de 10", 4, 10, "Geladeira");
        assertEquals(1, ParcelTag.parse("Curso 12/12").remaining());
    }

    @Test
    public void ignoresTextWithoutAValidParcel() {
        assertNull(ParcelTag.parse("UBER TRIP"));
        assertNull(ParcelTag.parse("MAGLU 5/12 SONY"));
        assertNull(ParcelTag.parse("Loja 13/12"));
        assertNull(ParcelTag.parse("Loja 0/12"));
        assertNull(ParcelTag.parse("Loja 1/1"));
        assertNull(ParcelTag.parse("5/12"));
        assertNull(ParcelTag.parse("Loja 2026/12"));
        assertNull(ParcelTag.parse(null));
    }
}
