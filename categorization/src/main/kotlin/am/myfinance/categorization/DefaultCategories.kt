package am.myfinance.categorization

/** Seed data for the 22 default categories. `systemKey` is stable; names are localized in the UI. */
data class CategorySeed(val key: String, val name: String, val icon: String, val color: Long, val essential: Boolean, val defaultGroupKey: String? = null)

object DefaultCategories {
    const val UNCATEGORIZED = "uncategorized"
    const val TRANSFERS = "transfers"
    const val CASH = "cash_withdrawals"
    const val LOANS = "loans_financial"

    val ALL: List<CategorySeed> = listOf(
        CategorySeed("groceries", "Groceries", "shopping_cart", 0xFF43A047, true, "household"),
        CategorySeed("restaurants", "Restaurants and Cafes", "restaurant", 0xFFFB8C00, false),
        CategorySeed("transportation", "Transportation", "directions_bus", 0xFF1E88E5, true),
        CategorySeed("fuel", "Fuel", "local_gas_station", 0xFF6D4C41, true, "car"),
        CategorySeed("car_maintenance", "Car Maintenance", "build", 0xFF546E7A, true, "car"),
        CategorySeed("shopping", "Shopping", "shopping_bag", 0xFFD81B60, false),
        CategorySeed("electronics", "Electronics", "devices", 0xFF3949AB, false),
        CategorySeed("clothing", "Clothing", "checkroom", 0xFF8E24AA, false),
        CategorySeed("family", "Family", "family_restroom", 0xFFE53935, true, "family"),
        CategorySeed("children", "Children", "child_care", 0xFFFFB300, true, "children"),
        CategorySeed("healthcare", "Healthcare", "medical_services", 0xFFE53935, true),
        CategorySeed("pharmacy", "Pharmacy", "medication", 0xFF00897B, true),
        CategorySeed("home", "Home", "home", 0xFF7CB342, true, "household"),
        CategorySeed("utilities", "Utilities", "bolt", 0xFFFDD835, true, "household"),
        CategorySeed("entertainment", "Entertainment", "theaters", 0xFFAB47BC, false),
        CategorySeed("subscriptions", "Subscriptions", "subscriptions", 0xFF5E35B1, false),
        CategorySeed("travel", "Travel", "flight", 0xFF039BE5, false),
        CategorySeed(LOANS, "Loans and Financial Payments", "account_balance", 0xFF455A64, true),
        CategorySeed(TRANSFERS, "Transfers", "swap_horiz", 0xFF78909C, false),
        CategorySeed(CASH, "Cash Withdrawals", "local_atm", 0xFF8D6E63, false),
        CategorySeed("other", "Other", "more_horiz", 0xFF9E9E9E, false),
        CategorySeed(UNCATEGORIZED, "Uncategorized", "help_outline", 0xFFBDBDBD, false),
    )

    data class GroupSeed(val key: String, val name: String, val color: Long)

    val GROUPS = listOf(
        GroupSeed("personal", "Personal", 0xFF3F51B5),
        GroupSeed("family", "Family", 0xFFE91E63),
        GroupSeed("children", "Children", 0xFFFFA000),
        GroupSeed("car", "Car", 0xFF607D8B),
        GroupSeed("household", "Household", 0xFF4CAF50),
    )
}
