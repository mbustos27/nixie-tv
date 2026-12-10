// SPDX-FileCopyrightText: 2026 Nixie contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.mbustos27.nixie.tv.library

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TV 1.1.1 (F4, Google's top-navigation rule): the first Back from a library's titles goes up to the top bar, whose Back
 * goes home. Only in a music video subfolder does it go to the tabs first, whose Back goes up a folder: no folder is
 * skipped on the way out, and Back never traps.
 */
class NixieBackToBarTest {

    @Test
    fun `from a library's titles the first Back goes to the bar`() {
        assertTrue(nixieBackToBar(inFolders = false, folderDepth = 0))
    }

    @Test
    fun `at the top of the folder view it goes to the bar too`() {
        assertTrue(nixieBackToBar(inFolders = true, folderDepth = 0))
    }

    @Test
    fun `in a subfolder it goes to the tabs, whose Back goes up a folder`() {
        assertFalse(nixieBackToBar(inFolders = true, folderDepth = 1))
        assertFalse(nixieBackToBar(inFolders = true, folderDepth = 3))
    }

    @Test
    fun `a folder path left over from the folder view does not hold Back in the grid`() {
        assertTrue(nixieBackToBar(inFolders = false, folderDepth = 2))
    }
}
