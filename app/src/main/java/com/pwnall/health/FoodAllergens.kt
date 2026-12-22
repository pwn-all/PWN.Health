package com.pwnall.health

import java.util.Locale

/**
 * Which of the fourteen declarable allergens a catalogue food usually contains.
 *
 * This is a **reminder to read the packet**, and the wording everywhere it is printed says so. It
 * is not an ingredient list: the catalogue holds a name, a group and a nutrition table, and nobody
 * told this app what went into a particular manufacturer's biscuit. What it can do is recognise
 * that a food called "cheesecake" is a milk food and a food called "pad thai" is a peanut one, and
 * put that in front of somebody before they tap it.
 *
 * Two rules keep it from being dangerous:
 *
 * 1. **A miss is not a clearance.** The app never says a food is free of anything. An allergen not
 *    listed here means this matcher did not recognise one, which is not evidence of absence, and no
 *    screen may phrase it as such.
 * 2. **A false positive is cheap; a false negative is not.** Where a keyword is ambiguous the
 *    matcher takes the reading that flags, not the one that stays quiet — "soy sauce" carries both
 *    soy and gluten, because it usually does.
 *
 * The one place that rule is inverted is the word "nut", and deliberately. Annex II names eight
 * tree nuts; a coconut, a chestnut, a nutmeg, a doughnut and a butternut squash are not among them,
 * and matching the substring would put four of them on the list and teach a person to ignore it.
 * The matcher names the eight.
 */
internal object FoodAllergens {
    /**
     * The allergens a food of this name usually contains.
     *
     * Matched against the English name, its detail and its search aliases, because every row of the
     * catalogue carries an English name and only about half carry a Russian one. Lower-cased and
     * matched word by word against every allergen's table, never stopping at the first one found:
     * "Cheese crackers with peanut butter" has to answer milk, gluten and peanuts at once.
     *
     * Not by the ways a plain food is also served: the source files its breaded, buttered and creamed variants
     * under the one row, as pieces behind a comma, and an egg boiled is no milk for the one fried in butter.
     */
    internal fun of(food: TopFood): Set<Allergen> = named(
        (listOf(food.name.en, food.detail.en) + food.aliases.filterNot(::isServedSo)).joinToString(" "),
    )

    private fun isServedSo(alias: String): Boolean =
        alias.startsWith(' ') || alias.contains("breaded", ignoreCase = true) || alias.startsWith("fried chicken")

    /**
     * What a food a person named in words of their own usually contains, in any of the app's languages. A [detail] is
     * read for its words alone: "boiled" finds the first row served so, and that is an octopus.
     */
    internal fun typed(name: String, detail: String = ""): Set<Allergen> = named(name) + allergensInOtherWords(name) +
        catalogNamesake(name)?.allergens.orEmpty() + named(detail) + allergensInOtherWords(detail)

    /** What a dish of this English name usually contains: a photograph's own label, whatever row it was read as. */
    internal fun named(words: String): Set<Allergen> {
        val text = " ${words.lowercase(Locale.ROOT)} ".replace(NOT_A_LETTER, " ")
        return Allergen.entries
            .filter { allergen ->
                // The decoys come out first, and only for the allergen they decoy. "Peanut butter"
                // stops being a milk food before the milk words are looked for, and goes on being a
                // peanut one, because the peanut pass never saw the phrase removed.
                val searched = DECOYS[allergen].orEmpty().fold(text) { carried, decoy ->
                    carried.replace(decoy, "")
                }
                KEYWORDS.getValue(allergen).any { keyword -> searched.holds(keyword) }
            }
            .toSet()
    }

    /**
     * Whether the text holds this keyword as a word, allowing only the plural.
     *
     * A prefix match would be tempting — it catches every plural at once — and it is exactly how
     * "carp" finds carpaccio, "pie" finds piece and "tart" finds tartare. The plural is the only
     * ending allowed, so mussels, crackers and walnuts are found and those three are not.
     *
     * A keyword with a space in it is a phrase and is matched as one, with the same plural on its
     * last word: the catalogue's row is "Brazil nuts", and its apricots and hot dogs are plural too.
     */
    private fun String.holds(keyword: String): Boolean =
        " $keyword " in this || " ${keyword}s " in this || " ${keyword}es " in this ||
            (keyword.endsWith('y') && " ${keyword.dropLast(1)}ies " in this)

    /**
     * Everything that is not a letter becomes a space, so a keyword can be matched as a whole word.
     *
     * This is the single change that keeps the matcher honest. As substrings, "oat" is inside
     * "goat", "ale" inside "kale", "pie" inside "piece", "sole" inside "casserole", "carp" inside
     * "carpaccio" and "eel" inside "peel" — six wrong answers from six right keywords. As words
     * they are none of them a match, and the list stays readable.
     */
    private val NOT_A_LETTER = Regex("[^\\p{L}]+")

    /**
     * Phrases that cancel one allergen's keywords without touching another's.
     *
     * A nut butter is not a dairy butter, a coconut is not a milk, an aubergine is not an egg and a
     * courgette "caviar" is not a fish, and each of them is a word a person would otherwise be warned
     * about every time they logged one. They are removed only from the pass for the allergen they
     * mislead: an almond milk stops being a milk and goes on being an almond, so no nut butter or nut
     * milk is a decoy for the nut.
     */
    private val DECOYS: Map<Allergen, List<Regex>> = mapOf(
        Allergen.MILK to listOf(
            "peanut butter", "almond butter", "cashew butter", "nut butter", "shea butter",
            "cocoa butter", "apple butter", "butter bean", "butter beans", "coconut milk",
            "almond milk", "soy milk", "soya milk", "oat milk", "rice milk", "coconut cream",
            "butterhead", "butterfly", "bean curd", "soybean curd",
            "non dairy", "dairy free", "rice cake", "radish cake", "scallion pancake",
            "kimchi pancake", "mung bean pancake", "rice pancake", "cabbage pancake", "pea protein powder",
            "vegan protein powder", "plant protein powder",
        ),
        Allergen.EGGS to listOf(
            "eggplant",
            "eggplants",
            "rice cake",
            "radish cake",
            "english muffin",
            "fried rice flour",
        ),
        Allergen.FISH to listOf(
            "shellfish", "cuttlefish", "jellyfish", "fish sauce free", "fish shaped", "fish fragrant", "sushi rice",
            "squash caviar", "eggplant caviar",
        ),
        Allergen.GLUTEN to listOf(
            "fried rice flour",
            "rice cake",
            "radish cake",
            "buckwheat porridge",
            "millet porridge",
            "cornmeal porridge",
            "tart cherry",
            "tart cherries",
        ),
        Allergen.SOY to listOf("fried rice flour", "fried rice ball"),
    ).mapValues { (_, phrases) ->
        phrases.map { Regex(" ${Regex.escape(it)}(?= )") }
    }

    /** Sold on a bun with cheese, whatever the name on the box says. */
    private val BURGERS = listOf(
        "big mac",
        "whopper",
        "mcdouble",
        "quarter pounder",
        "big tasty",
        "big hit",
        "chicken premier",
        "baconator",
    )

    /** Dishes made with soy sauce, which is soy and wheat. */
    private val SOY_SAUCE_DISHES = listOf(
        "teriyaki", "hoisin", "kung pao", "general tso", "chop suey", "lo mein", "chow mein", "fried rice",
        "chaufa", "lomo saltado", "char siu", "bulgogi", "galbi", "yakitori", "bibimbap", "red braised",
        "three cup chicken", "sweet and sour pork", "sukiyaki", "yakisoba", "sweet and sour chicken", "lemon chicken",
        "gyudon", "twice cooked pork", "sweet bean sauce", "lu rou fan", "di san xian", "hot and sour soup",
    )

    /** Batters and cakes made with eggs and milk; their flour is in the gluten list with every other flour. */
    private val BATTERS = listOf(
        "cake", "pancake", "waffle", "crepe", "blini", "muffin", "brownie", "brioche", "cupcake",
    )

    /**
     * The words that name each allergen in a food's name.
     *
     * Kept in code rather than in the catalogue's CSV: the CSV is generated by a script from USDA's
     * own tables, which carry no allergen column, so a column here would be five thousand judgements
     * nobody could review. A table of keywords is a few hundred, and a test can hold it to the traps.
     *
     * A keyword is matched as a whole word, so a compound is a word of its own: "cheeseburger" is
     * not "cheese" and "swordfish" is not "fish" until this table says so. The ones the catalogue
     * holds are listed one by one rather than matched by the word inside them, because sweetbreads,
     * breadfruit, headcheese and jellyfish are built from the same words and hold none of the
     * allergens. Every key is written the way the text looks once its punctuation has become
     * spaces, which is why za'atar is two words here.
     */
    private val KEYWORDS: Map<Allergen, List<String>> = mapOf(
        Allergen.GLUTEN to listOf(
            "wheat", "spelt", "khorasan", "rye", "barley", "oat", "oats", "oatmeal", "porridge",
            "bread", "toast", "bun", "roll",
            "bagel", "baguette", "brioche", "croissant", "pasta", "spaghetti", "macaroni", "noodle",
            "lasagna", "lasagne", "ravioli", "gnocchi", "couscous", "bulgur", "semolina", "cracker",
            "biscuit", "rusk", "vol au vent",
            "cookie", "cake", "pastry", "pie", "tart", "pizza", "dough", "batter", "breaded",
            "pancake", "waffle", "muffin", "cereal", "granola", "muesli", "pretzel", "crouton",
            "dumpling", "pelmeni", "vareniki", "pierogi", "blin", "blini", "crepe", "pasty", "beer", "ale", "stout",
            "soy sauce", "seitan", "farro", "flour", "tortilla", "pita", "naan", "wrap", "sandwich",
            "burger", "hot dog", "donut", "doughnut", "churro", "strudel", "baklava",
            "ramen", "udon", "tortellini", "brownie", "battered", "toastie", "spanakopita", "mcmuffin",
            "hamburger", "cheeseburger", "chiliburger", "chefburger",
            "flatbread", "cornbread", "gingerbread", "shortbread", "breadstick", "breadcrumb",
            "cheesecake", "shortcake", "fruitcake", "hotcake", "johnnycake",
            "crumpet", "scone", "yorkshire pudding", "popover", "spoonbread", "challah", "focaccia", "bruschetta",
            "matzo", "lefse", "paratha", "chapati", "roti", "puri", "samosa", "samsa", "cheburek", "pirozhok",
            "pirozhki", "empanada", "salteña", "knish", "turnover", "calzone", "curry puff", "kottu", "momo",
            "wonton", "potsticker", "lo mein", "chow mein", "tabbouleh", "freekeh", "frik", "haggis", "malt",
            "malted", "weetabix", "cheerios", "frosties", "corn flake", "bran flake", "great grains",
            "breakfast pocket", "hot pocket", "pan dulce", "cinnamon danish", "stuffing", "burrito", "chimichanga",
            "fajita", "quesadilla", "soft taco", "shawarma", "doner", "gyro", "sub", "sloppy joe", "chili dog",
            "pig in a blanket", "bunny chow", "subway", "hush puppies", "tempura", "katsu", "korokke", "croquette",
            "croquetas", "coxinha", "schnitzel", "wellington", "cordon bleu", "chicken kiev", "country fried",
            "nugget", "mcnuggets", "popcorn chicken", "chicken strip", "chick n strips", "fried chicken",
            "chicken tender", "onion ring",
            "meat cutlet", "meatball", "meatloaf", "salisbury steak", "chowder", "gumbo", "beef gravy",
            "turkey gravy", "chicken gravy", "meat gravy", "mushroom gravy", "sausage gravy", "onion gravy",
            "jus gravy", "and gravy", "beef with gravy", "turkey with gravy", "steak with gravy",
            "potato with gravy", "white sauce", "béchamel", "bechamel", "moussaka", "musaka", "beef stroganoff",
            "souffle", "japanese curry", "gochujang", "tteokbokki", "vegetarian meatball", "vegetarian fillet",
            "meatless chicken", "meatless frankfurter", "meatless bacon", "torte", "trifle", "apple crumble",
            "fruit crumble", "berry crumble", "cobbler", "cherry crisp", "peach crisp", "crisp apple",
            "crisp berry", "fritter", "beignet", "cruller", "buñuelo", "sopaipilla", "panettone", "madeleine",
            "canelé", "baba au rhum", "clafoutis", "chausson", "biscotti", "rugelach", "ladyfinger", "gingersnap",
            "wafer", "kit kat", "twix", "kinder bueno", "ferrero", "pocky", "krackel", "basbousa", "kunafa",
            "zlabia", "zoolbia", "gulab jamun", "lamington", "nanaimo", "malva pudding", "sticky toffee",
            "spotted dick", "christmas pudding", "bread pudding", "michelada", "khachapuri", "banh mi", "oreo",
            "orecchiette", "orzo", "minestrone", "wedding soup", "mcgriddles", "big breakfast", "dim sim", "esfiha",
            "frikandel", "kvass", "harira", "budae jjigae", "bobotie",
        ) + BURGERS + SOY_SAUCE_DISHES,
        Allergen.CRUSTACEANS to listOf(
            "shrimp", "prawn", "gambas", "crab", "lobster", "crayfish", "crawfish", "langoustine",
            "krill", "scampi",
            "seafood", "shellfish", "frutti di mare", "paella", "bouillabaisse", "jambalaya", "gumbo", "laksa", "shito",
            "pad thai", "kimchi",
        ),
        Allergen.EGGS to listOf(
            "egg", "omelet", "omelette", "mayonnaise", "mayo", "meringue", "frittata", "quiche",
            "custard", "eggnog", "tiramisu", "hollandaise", "carbonara",
            "challah", "french toast", "popover", "yorkshire pudding", "matzo", "souffle", "flan", "mousse",
            "macaron", "macaroon", "madeleine", "canelé", "clafoutis", "ladyfinger", "trifle", "torte",
            "panettone", "lamington", "eclair", "cream puff", "profiterole", "beignet", "cruller", "donut",
            "doughnut", "nougat", "zefir", "caesar", "ranch", "thousand island", "russian dressing",
            "tartar sauce", "remoulade", "aioli", "coleslaw", "potato salad", "chicken salad", "tuna salad",
            "ham salad", "cobb salad", "bibimbap", "huevos", "fried rice", "chaufa", "pad thai", "chiles rellenos",
            "chicken kiev", "schnitzel", "tempura", "meatball", "meatloaf", "wonton", "lo mein", "chow mein",
            "moussaka", "musaka", "pisco sour", "waldorf", "béarnaise", "bearnaise", "pavlova", "lemon curd",
            "adjarian", "mcgriddles", "big breakfast", "bobotie", "causa limeña", "okroshka", "doro wat",
        ) + BATTERS,
        Allergen.FISH to listOf(
            "salmon", "tuna", "cod", "trout", "mackerel", "sardine", "herring", "anchovy", "anchovies", "halibut",
            "sea bass", "pollock", "tilapia", "carp", "perch", "sprat", "caviar", "roe", "surimi",
            "fish", "haddock", "sole", "snapper", "mahi", "catfish", "pike", "eel", "worcestershire",
            "swordfish", "monkfish", "whitefish", "bluefish", "rockfish", "sablefish", "tilefish",
            "butterfish", "wolffish", "milkfish", "saltfish", "sunfish", "lingcod",
            "hake", "bream", "capelin", "saury", "pomfret", "arctic char", "plaice", "snakehead", "croaker",
            "bass", "cusk", "ling", "scup", "cisco", "walleye", "white sucker", "burbot", "orange roughy", "shad",
            "smelt", "mullet", "freshwater drum", "pompano", "turbot", "sheepshead", "shark", "grouper",
            "sturgeon", "yellowtail", "hilsa", "seafood", "frutti di mare", "sushi", "sashimi", "chirashizushi",
            "nigiri", "unagi", "ceviche", "poke bowl", "lau lau", "bouillabaisse", "bottarga", "gravlax", "lox",
            "kipper", "bacalao", "bacalhau", "kedgeree", "taramasalata", "dashi", "caesar", "kimchi", "larb",
            "krapow", "som tam", "tom yum", "tom kha", "nam tok", "panang", "green curry", "red curry", "pad thai",
            "shito", "flounder", "imitation crab", "imitation scallop",
        ),
        Allergen.PEANUTS to listOf(
            "peanut", "groundnut", "arachis", "satay", "pad thai",
            "mixed nut", "trail mix", "with nut", "and nut", "nuts in syrup", "kung pao", "massaman", "gado gado",
            "rujak", "kare kare", "snickers", "butterfinger", "payday", "goodbar", "oh henry", "whatchamacallit",
            "reese", "mole poblano",
        ),
        Allergen.SOY to listOf(
            "soy", "soya", "soybean", "soymilk", "tofu", "edamame", "miso", "tempeh",
            "natto", "okara", "yuba", "tamari", "ponzu", "shoyu", "doenjang", "ssamjang", "gochujang", "tteokbokki",
            "nutella", "textured vegetable protein", "meatless chicken", "meatless frankfurter", "meatless bacon",
            "vegetarian sausage", "vegetarian meatball", "vegetarian fillet", "vegetarian deli",
            "meal replacement", "slimfast", "protein bar",
        ) + SOY_SAUCE_DISHES,
        Allergen.MILK to listOf(
            "milk", "cheese", "yogurt", "yoghurt", "butter", "cream", "kefir", "curd", "cottage",
            "ricotta", "mozzarella", "parmesan", "parmigiana", "parmigiano", "feta", "cheddar",
            "brie", "camembert", "gouda",
            "borscht", "bouchée", "kulcha", "patty melt", "crema", "raffaello",
            "mascarpone", "whey", "casein", "latte", "cappuccino", "smetana", "tvorog", "ghee",
            "custard", "tiramisu", "alfredo", "gelato", "kashk",
            "cheeseburger", "cheesecake", "milkshake", "buttermilk", "buttercream", "buttered",
            "butterscotch", "creamed", "creamy", "creamer",
            "dairy", "eggnog", "burrata", "scamorza", "fromage", "petit suisse", "fraîche", "fraiche", "paneer",
            "provolone", "queso", "havarti", "chhena", "dulce de leche", "con leche", "tres leches", "panna cotta",
            "whipped topping", "dessert topping", "pudding", "flan", "mousse", "sundae", "banana split",
            "mcflurry", "plombir", "sherbet", "trifle", "fudge", "caramel", "souffle", "chocolate", "snickers",
            "twix", "mars bar", "kit kat", "kinder", "ferrero", "krackel", "caramello", "butterfinger", "goodbar",
            "oh henry", "whatchamacallit", "skor", "macchiato", "mocha", "white russian", "brandy alexander",
            "atole", "licuado", "batido", "bubble tea", "hot cocoa", "protein powder", "protein shake",
            "mass gainer", "slimfast", "meal replacement", "lassi", "ayran", "barfi", "sandesh", "rasgulla",
            "gulab jamun", "firni", "kheer", "kunafa", "cannoli", "pizza", "calzone", "lasagna", "lasagne",
            "quiche", "risotto", "pesto", "vodka sauce", "white sauce", "béchamel", "bechamel", "chowder",
            "bisque", "gratin", "scalloped potato", "mashed potato", "tartiflette", "moussaka", "musaka",
            "stroganoff", "tikka masala", "korma", "cordon bleu", "chicken kiev", "nacho", "quesadilla",
            "enchilada", "chilaquiles", "chiles rellenos", "chiles en nogada", "caesar", "ranch", "cobb salad",
            "croissant", "clafoutis", "yorkshire pudding", "donut", "doughnut", "carbonara", "protein bar",
            "mcgriddles", "big breakfast", "bobotie", "biryani", "nutella", "khachapuri",
        ) + BURGERS + BATTERS,
        // The eight the regulation names, and nothing that merely ends in "nut".
        Allergen.TREE_NUTS to listOf(
            "almond", "hazelnut", "walnut", "cashew", "pecan", "brazil nut", "pistachio", "tree nut",
            "macadamia", "marzipan", "praline", "nutella", "gianduja", "amlou",
            "mixed nut", "trail mix", "with nut", "and nut", "nuts in syrup", "baklava", "granola", "muesli",
            "macaron", "nougat", "ferrero", "kinder bueno", "skor", "pesto", "barfi", "nogada", "mai tai",
            "waldorf", "stollen", "bastani", "nut filling", "nut pastry", "frangipane", "mole poblano",
        ),
        Allergen.CELERY to listOf(
            "celery",
            "celeriac",
            "bouillon",
            "vegetable juice",
            "bloody mary",
            "waldorf",
            "stock",
            "minestrone",
            "caponata",
        ),
        Allergen.MUSTARD to listOf(
            "mustard",
            "dijon",
            "caesar",
            "remoulade",
            "tartar sauce",
            "vinaigrette",
            "potato salad",
            "mango pickle",
        ),
        Allergen.SESAME to listOf(
            "sesame", "tahini", "halva", "hummus", "za atar", "zaatar",
            "hoisin", "bibimbap", "namul", "kimbap", "gimbap", "baba ghanoush", "baba ganoush", "mutabal",
            "shawarma", "mole poblano",
        ) + BURGERS,
        // Wine and dried fruit are the two everyday foods routinely over the 10 mg/kg line.
        Allergen.SULPHITES to listOf(
            "wine", "raisin", "dried apricot", "prune", "sultana",
            "sangria", "champagne", "prosecco", "vermouth", "mimosa", "spritz", "cider", "balsamic",
        ),
        Allergen.LUPIN to listOf("lupin", "lupine", "lupini"),
        Allergen.MOLLUSCS to listOf(
            "mussel", "oyster", "squid", "calamari", "octopus", "pulpo", "scallop", "clam",
            "snail", "escargot", "cuttlefish", "abalone", "whelk",
            "conch", "cockle", "periwinkle", "mollusk", "seafood", "shellfish", "frutti di mare", "paella",
            "bouillabaisse",
        ),
    )
}
