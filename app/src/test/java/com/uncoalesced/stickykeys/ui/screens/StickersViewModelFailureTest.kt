// Engineered by uncoalesced
package com.uncoalesced.stickykeys.ui.screens

import com.uncoalesced.stickykeys.stickercore.domain.repository.StickerRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34])
class StickersViewModelFailureTest {
    private val repository = mockk<StickerRepository>(relaxed = true)

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `a failed deleteSticker database write does not crash`() {
        coEvery { repository.deleteSticker(any()) } throws IllegalStateException("closed")
        val vm = StickersViewModel(repository)

        vm.deleteSticker("id")

        coVerify(exactly = 1) { repository.deleteSticker("id") }
    }

    @Test
    fun `a failed toggleFavourite database write does not crash`() {
        coEvery { repository.toggleFavourite(any()) } throws IllegalStateException("closed")
        val vm = StickersViewModel(repository)

        vm.toggleFavourite("id")

        coVerify(exactly = 1) { repository.toggleFavourite("id") }
    }

    @Test
    fun `a failed addCategory database write does not crash`() {
        coEvery { repository.saveCategory(any()) } throws IllegalStateException("closed")
        val vm = StickersViewModel(repository)

        vm.addCategory("Reaction")

        coVerify(exactly = 1) { repository.saveCategory(any()) }
    }
}
