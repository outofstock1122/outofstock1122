package am.myfinance.categorization

/**
 * Built-in offline knowledge: keywords in *normalized* (transliterated latin) form, matched as whole tokens
 * against [am.myfinance.core.text.MerchantNormalizer.normalize] output. Covers EN/RU/HY spellings.
 * `known` = specific merchant brands (higher confidence) vs generic words.
 */
object KeywordDictionary {
    data class Entry(val categoryKey: String, val keyword: String, val known: Boolean)

    private fun known(cat: String, vararg kw: String) = kw.map { Entry(cat, it, true) }
    private fun generic(cat: String, vararg kw: String) = kw.map { Entry(cat, it, false) }

    val ENTRIES: List<Entry> = buildList {
        addAll(known("groceries", "sas", "yerevan city", "carrefour", "evrika", "nor zovk", "parma", "megamall", "magnit", "pyaterochka", "spar", "lidl", "aldi"))
        addAll(generic("groceries", "supermarket", "supermarket", "grocery", "groceries", "produkty", "produkti", "minimarket", "market", "supermarketi", "mterk", "mterayin"))
        addAll(known("restaurants", "wolt", "glovo", "yandex eda", "menu am", "tashir pizza", "kfc", "mcdonald", "mcdonalds", "starbucks", "jazzve", "kalabok", "dodo pizza", "burger king"))
        addAll(generic("restaurants", "restaurant", "restoran", "cafe", "kafe", "coffee", "kofe", "kofeynya", "pizza", "pizzeria", "burger", "sushi", "bar", "pub", "tavern", "bistro", "bakery", "pekarnya", "lavash", "khorovats", "chasharan", "sрjaran", "srjaran"))
        addAll(known("transportation", "yandex go", "yandex taxi", "gg", "uber", "bolt", "metro"))
        addAll(generic("transportation", "taxi", "taksi", "bus", "avtobus", "parking", "parkovka", "kayanatexi", "transport", "railway", "zhd"))
        addAll(known("fuel", "max oil", "cps", "flash", "gazprom", "lukoil", "rompetrol", "shell", "socar", "mega oil"))
        addAll(generic("fuel", "fuel", "petrol", "benzin", "azs", "gas station", "lcakayan", "vareliq"))
        addAll(generic("car_maintenance", "car wash", "avtomoyka", "moyka", "autoservice", "avtoservis", "servis", "tire", "tyre", "shina", "shinomontazh", "avtomas", "auto parts", "avtozapchasti", "inspection"))
        addAll(known("shopping", "wildberries", "ozon", "aliexpress", "amazon", "temu", "shein", "yerevan mall", "dalma", "rio mall", "ebay"))
        addAll(generic("shopping", "mall", "shop", "store", "univermag", "khanut"))
        addAll(known("electronics", "zigzag", "vega", "mobile centre", "mobile center", "technoline", "samsung store", "apple store", "istore"))
        addAll(generic("electronics", "electronics", "elektronika", "tekhnika", "gadget"))
        addAll(known("clothing", "zara", "h m", "lc waikiki", "mango", "bershka", "pull bear", "adidas", "nike", "massimo dutti", "stradivarius", "colin s", "defacto"))
        addAll(generic("clothing", "odezhda", "obuv", "shoes", "fashion", "boutique", "hagust"))
        addAll(generic("children", "kids", "detskiy", "detskie", "toys", "igrushki", "kindergarten", "detsad", "mankapartez", "manuk", "school", "shkola", "dprots"))
        addAll(generic("healthcare", "clinic", "klinika", "hospital", "bolnitsa", "medical", "medcenter", "dental", "stomatologiya", "laboratory", "diagnostic", "hivandanoc", "bzhshkakan"))
        addAll(known("pharmacy", "natali pharm", "alfa pharm", "36 6"))
        addAll(generic("pharmacy", "pharmacy", "pharm", "apteka", "deghatun", "dekhatun"))
        addAll(known("home", "ikea", "leroy merlin", "homeland"))
        addAll(generic("home", "furniture", "mebel", "kahouyq", "hardware", "stroy", "household"))
        addAll(known("utilities", "ena", "veolia", "gazprom armenia", "ucom", "beeline", "team telecom", "viva", "vivacell", "vivacell mts", "rostelecom"))
        addAll(generic("utilities", "electricity", "elektroenergiya", "water", "vodokanal", "utility", "kommunal", "internet", "mobile"))
        addAll(known("entertainment", "steam", "playstation", "kinopark", "moscow cinema", "cinema star", "xbox"))
        addAll(generic("entertainment", "cinema", "kino", "kinoteatr", "theatre", "theater", "teatr", "concert", "kontsert", "museum", "bowling", "club"))
        addAll(known("subscriptions", "netflix", "spotify", "youtube", "icloud", "apple com bill", "google one", "chatgpt", "openai", "adobe", "microsoft", "yandex plus", "disney", "patreon"))
        addAll(generic("subscriptions", "subscription", "podpiska"))
        addAll(known("travel", "booking", "airbnb", "aeroflot", "flyone", "wizz", "ryanair", "pegasus", "turkish airlines", "zvartnots"))
        addAll(generic("travel", "hotel", "otel", "hostel", "airlines", "avia", "airport", "aeroport", "travel", "tour"))
        addAll(generic("loans_financial", "loan", "kredit", "credit", "insurance", "strakhovanie", "apahovagrutyun", "varq"))
    }
}
