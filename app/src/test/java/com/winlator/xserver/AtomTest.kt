package com.winlator.xserver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AtomTest {

    @Test
    fun predefinedAtomsKeepTheirProtocolIds() {
        assertEquals(1, Atom.getId("PRIMARY"))
        assertEquals(31, Atom.getId("STRING"))
        assertEquals(67, Atom.getId("WM_CLASS"))
        assertEquals(68, Atom.getId("WM_TRANSIENT_FOR"))
        assertEquals("WM_CLASS", Atom.getName(67))
    }

    @Test
    fun nullNameIsNone() {
        assertEquals(0, Atom.getId(null))
    }

    @Test
    fun unknownNameIsMinusOne() {
        assertEquals(-1, Atom.getId("ATOM_TEST_NEVER_INTERNED"))
    }

    @Test
    fun internReturnsTheSameIdAndGetIdFindsIt() {
        val id = Atom.internAtom("ATOM_TEST_INTERNED")
        assertTrue(id > 68)
        assertEquals(id, Atom.internAtom("ATOM_TEST_INTERNED"))
        assertEquals(id, Atom.getId("ATOM_TEST_INTERNED"))
        assertEquals("ATOM_TEST_INTERNED", Atom.getName(id))
        assertTrue(Atom.isValid(id))
        assertFalse(Atom.isValid(0))
    }
}
