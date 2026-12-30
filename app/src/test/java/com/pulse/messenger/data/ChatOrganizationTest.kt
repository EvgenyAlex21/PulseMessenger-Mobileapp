package com.pulse.messenger.data

import org.junit.Assert.assertEquals
import org.junit.Test

class ChatOrganizationTest {
    private fun chat(
        id: String,
        kind: ChatKind = ChatKind.PERSONAL,
        archived: Boolean = false,
        favorite: Boolean = false,
        pinned: Boolean = false,
        folder: String? = null,
        title: String = id
    ) = ChatUi(
        id = id, title = title, initials = title.take(1), subtitle = "", lastMessage = "message $id",
        time = "12:00", kind = kind, archived = archived, favorite = favorite, pinned = pinned,
        folderName = folder
    )

    @Test fun allHidesArchivedAndSortsPinnedThenFavorite() {
        val input = listOf(
            chat("normal"), chat("fav", favorite = true), chat("pinned", pinned = true),
            chat("archived", archived = true)
        )
        assertEquals(listOf("pinned", "fav", "normal"), organizeChats(input, "Все", "").map { it.id })
    }

    @Test fun archiveContainsOnlyArchivedChats() {
        val input = listOf(chat("a"), chat("b", archived = true), chat("c", archived = true, favorite = true))
        assertEquals(listOf("b", "c"), organizeChats(input, "Архив", "").map { it.id })
    }

    @Test fun favoritesExcludeArchivedChats() {
        val input = listOf(chat("a", favorite = true), chat("b", favorite = true, archived = true), chat("c"))
        assertEquals(listOf("a"), organizeChats(input, "Избранное", "").map { it.id })
    }

    @Test fun folderAndSearchAreCombined() {
        val input = listOf(
            chat("a", folder = "Работа", title = "Альфа"),
            chat("b", folder = "Работа", title = "Бета"),
            chat("c", folder = "Личное", title = "Альфа")
        )
        assertEquals(listOf("a"), organizeChats(input, "Работа", "альфа").map { it.id })
    }

    @Test fun typeFiltersExcludeArchived() {
        val input = listOf(chat("group", kind = ChatKind.GROUP), chat("old", kind = ChatKind.GROUP, archived = true), chat("personal"))
        assertEquals(listOf("group"), organizeChats(input, "Группы", "").map { it.id })
    }
}
