package com.spendchecker.core.categorize

enum class CategoryKind { EXPENSE, INCOME, TRANSFER }

/**
 * A spending category. [id] is a stable slug used as the DB primary key.
 * [description] is what the embedding model compares merchants against, so it lists
 * typical merchants and words for that category.
 */
data class CategoryDef(
    val id: String,
    val name: String,
    val kind: CategoryKind,
    val icon: String,
    val colorHex: String,
    val description: String,
)

object DefaultCategories {
    const val UNCATEGORISED = "uncategorised"
    const val INCOME = "income"
    const val TRANSFERS = "transfers"
    const val CASH = "cash"

    val ALL: List<CategoryDef> = listOf(
        CategoryDef("food", "Food & Dining", CategoryKind.EXPENSE, "restaurant", "#E4572E",
            "food delivery, restaurant, cafe, coffee, tea stall, pizza, burger, biryani, dining, bakery, sweets shop, dhaba, bhavan, tiffin center, mess, canteen, momos, street food, beverages, brewery, pub, bar, kitchen, cakery, patisserie, ice cream parlour, coffee roasters, diner, eats, beer house, Swiggy, Zomato"),
        CategoryDef("groceries", "Groceries", CategoryKind.EXPENSE, "local_grocery_store", "#76B041",
            "groceries, supermarket, supermart, vegetables, fruits, kirana store, provision store, general store, dairy, milk booth, quick commerce, Blinkit, BigBasket, Zepto"),
        CategoryDef("shopping", "Shopping", CategoryKind.EXPENSE, "shopping_bag", "#F3A712",
            "online shopping, clothes, fashion store, clothing brand, department store, shopping mall, electronics store, mobile accessories, apparel, footwear, marketplace, liquor store, wine shop, spirits, alcohol, pet store, pet supplies, watch store, jewellers, Amazon, Flipkart, Myntra"),
        CategoryDef("transport", "Transport", CategoryKind.EXPENSE, "directions_car", "#29335C",
            "cab, taxi, auto rickshaw, ride, metro, fuel, petrol, diesel, parking, toll, city bus, rapid rail, tyres, automobile service, car rental, bike service, Uber, Ola, Rapido"),
        CategoryDef("travel", "Travel", CategoryKind.EXPENSE, "flight", "#5BC0EB",
            "flights, airline, air travel, train tickets, hotel, hotels and resorts, hostel, holiday, tours and travels, bus tickets, travel booking, IRCTC, MakeMyTrip"),
        CategoryDef("bills", "Bills & Utilities", CategoryKind.EXPENSE, "receipt_long", "#9BC53D",
            "electricity, water bill, piped gas, mobile recharge, broadband, internet service provider, cable TV, DTH, telecom, postpaid bill, Airtel, Jio, water purifier subscription, government fees, tax payment"),
        CategoryDef("entertainment", "Entertainment", CategoryKind.EXPENSE, "movie", "#C3423F",
            "movies, cinema, streaming, OTT subscription, music streaming, games, gaming zone, concerts, events, Netflix, Spotify, BookMyShow"),
        CategoryDef("health", "Health", CategoryKind.EXPENSE, "local_hospital", "#FA7921",
            "pharmacy, medical store, medicines, hospital, clinic, dental clinic, doctor, diagnostics, pathology lab, lab tests, healthcare, gym, fitness, salon, hair salon, beauty parlour, spa"),
        CategoryDef("housing", "Rent & Housing", CategoryKind.EXPENSE, "home", "#6D597A",
            "rent, house rent, apartment maintenance, housing society, landlord, home repairs, furniture, home cleaning service, housekeeping"),
        CategoryDef("education", "Education", CategoryKind.EXPENSE, "school", "#355070",
            "school fees, college, tuition classes, coaching institute, courses, books, exam fees, online learning"),
        CategoryDef("investments", "Investments", CategoryKind.TRANSFER, "trending_up", "#2A9D8F",
            "mutual fund, SIP, stocks, stock broking, demat account, fixed deposit, insurance premium, life insurance, Zerodha, Groww"),
        CategoryDef(CASH, "Cash", CategoryKind.EXPENSE, "payments", "#8D99AE",
            "ATM withdrawal, cash withdrawal"),
        CategoryDef(TRANSFERS, "Transfers", CategoryKind.TRANSFER, "swap_horiz", "#577590",
            "money sent to a person, friend, family, UPI transfer, self transfer"),
        CategoryDef(INCOME, "Income", CategoryKind.INCOME, "account_balance_wallet", "#43AA8B",
            "salary, refund, cashback, interest, money received"),
        CategoryDef(UNCATEGORISED, "Uncategorised", CategoryKind.EXPENSE, "help", "#ADB5BD",
            "unknown"),
    )

    /** Categories the embedding model may pick. Uncategorised is the fallback, not a target. */
    val MODEL_TARGETS: List<CategoryDef> = ALL.filter { it.id != UNCATEGORISED && it.id != INCOME }

    fun byId(id: String): CategoryDef? = ALL.firstOrNull { it.id == id }
}
