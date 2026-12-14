package com.masrofi.app.data

/** Built-in categories: key, emoji, ARGB color. Names come from string resources. */
object DefaultCategories {
    val list: List<Triple<String, String, Long>> = listOf(
        Triple("rent", "🏠", 0xFF5C6BC0),
        Triple("electricity", "💡", 0xFFFFB300),
        Triple("generator", "⚡", 0xFFF4511E),
        Triple("internet", "🌐", 0xFF039BE5),
        Triple("phone", "📱", 0xFF8E24AA),
        Triple("water", "💧", 0xFF00ACC1),
        Triple("fuel", "⛽", 0xFF6D4C41),
        Triple("groceries", "🛒", 0xFF43A047),
        Triple("restaurants", "🍽️", 0xFFE53935),
        Triple("transport", "🚕", 0xFFFDD835),
        Triple("health", "💊", 0xFFEC407A),
        Triple("family", "👨‍👩‍👧", 0xFF26A69A),
        Triple("debts", "💳", 0xFF546E7A),
        Triple("shopping", "🛍️", 0xFFAB47BC),
        Triple("other", "📦", 0xFF78909C),
    )

    fun build(): List<Category> = list.mapIndexed { i, (key, emoji, color) ->
        Category(key = key, emoji = emoji, color = color, sortOrder = i)
    }

    val emojiChoices = listOf(
        "🏠", "💡", "⚡", "🌐", "📱", "💧", "⛽", "🛒", "🍽️", "🚕", "💊", "👨‍👩‍👧", "💳", "🛍️", "📦",
        "🚗", "🔧", "🎓", "📚", "🎁", "🎉", "☕", "🍔", "🥖", "🐶", "👶", "💇", "🏋️", "✈️", "🎮",
        "🧾", "🏥", "🧴", "👕", "🕌", "⛪", "💰", "📺", "🔥", "🧹",
    )

    val colorChoices = listOf(
        0xFF5C6BC0, 0xFFFFB300, 0xFFF4511E, 0xFF039BE5, 0xFF8E24AA, 0xFF00ACC1, 0xFF6D4C41, 0xFF43A047,
        0xFFE53935, 0xFFFDD835, 0xFFEC407A, 0xFF26A69A, 0xFF546E7A, 0xFFAB47BC, 0xFF78909C, 0xFF7CB342,
    )
}
