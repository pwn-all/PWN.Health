package com.pwnall.health

/**
 * Caffeine of the catalogue's drinks, in milligrams per 100 g, for a cup picked in the food search
 * rather than in the caffeine dialog.
 *
 * The figures are USDA FoodData Central's (survey foods, 2024-10 release, and SR Legacy): the row's
 * own food where the catalogue has one, and the nearest of its kind for a brand or a local drink that
 * USDA does not list — an unlisted energy drink is read as "Energy Drink", a flat white as a latte, a
 * milk tea as tea with milk. Matcha has no figure there and takes the app's own ([CaffeineDrink.MATCHA]).
 *
 * Drinks only. Cocoa, chocolate milk and decaffeinated coffee hold 1 to 3 mg, and a square of dark
 * chocolate about 4, which is under the rounding of one cup. A drink with no fair stand-in — mate,
 * a matcha latte — is left out, and its field on the form is there to be filled by hand.
 */
internal val CATALOG_CAFFEINE_MG: Map<String, Double> by lazy {
    listOf(
        3_500.0 to "matcha_powder",
        212.0 to "coffee_espresso",
        199.0 to "coffee_cuban",
        142.0 to "coffee_macchiato",
        104.0 to "coffee_cafe_con_leche cortado",
        40.0 to "coffee_black coffee_brewed",
        37.0 to "coffee_iced_latte coffee_turkish arabic_coffee",
        36.0 to "latte coffee_cappuccino coffee_latte_with_non_dairy_milk flat_white raf_coffee",
        35.0 to "coffee_iced_cafe_mocha pumpkin_spice_latte caramel_macchiato",
        33.0 to "coffee_cafe_mocha frozen_coffee_drink caramel_frappuccino monster_energy",
        32.0 to "energy_drink_sugar_free",
        31.0 to "iced_coffee_brewed",
        30.0 to "monster_ultra monster_energy_drink_low_carb energy_drink_red_bull_sugar_free " +
            "energy_drink_low_calorie_monster",
        29.0 to "energy_drink energy_drink_red_bull adrenaline_rush burn_energy drive_me_original " +
            "flash_up_energy gorilla_energy",
        28.0 to "coffee_bottled_canned coffee_ready_to_drink_milk_based matcha_tea",
        26.0 to "coffee_pre_lightened coffee_instant_reconstituted greek_frappe liqueur_coffee_flavored",
        25.0 to "coffee_pre_sweetened_with_sugar instant_coffee_3_in_1 south_indian_filter_coffee " +
            "thai_iced_coffee vietnamese_iced_coffee_with_condensed_mi kopi_susu",
        24.0 to "coffee_bottled_canned_light",
        22.0 to "jagerbomb vodka_and_energy_drink",
        21.0 to "coffee_instant_chicory",
        20.0 to "tea tea_black_brewed coffee_ready_to_drink_iced",
        18.0 to "tea_iced_brewed",
        16.0 to "tea_hot_leaf_5",
        15.0 to "mountain_dew",
        12.0 to "tea_hot_leaf_3 tea_iced_bottled_9 tea_green_ready_to_drink_3 moroccan_mint_tea " +
            "soft_drink_cola_diet soft_drink_nfs_diet coca_cola_zero coca_cola_light pepsi_max dobry_cola_zero " +
            "black_russian",
        11.0 to "tea_iced_bottled_5 tea_kombucha tea_instant_unsweetened_2",
        9.0 to "cola dobry_cola evervess_cola dr_pepper soft_drink_nfs carbonated_reduced_sugar_cola " +
            "tea_hot_with_milk milk_tea_with_sugar masala_chai chai_latte teh_tarik hong_kong_milk_tea " +
            "thai_iced_tea sheer_chai tea_black_ready_to_drink lipton_ice_tea fuze_tea lipton_ice_tea_lemon",
        8.0 to "tea_bubble",
        7.0 to "rum_and_cola vodka_and_cola brandy_and_cola whiskey_and_cola fernet_with_cola",
        6.0 to "coffee_mocha_instant",
        5.0 to "tea_iced_bottled_7 tea_green_ready_to_drink_5 tea_iced_instant long_island_iced_tea white_russian",
    ).flatMap { (milligrams, ids) -> ids.split(' ').map { it to milligrams } }.toMap()
}

/** Caffeine of this much of a catalogue drink, or null where the row is not one that states it. */
internal fun DishItem.caffeineMg(): Double? = CATALOG_CAFFEINE_MG[food.id]?.let { it * grams / 100.0 }

/** The catalogue's plain waters: a glass of one is a glass of water, wherever it was picked. */
private val PLAIN_WATER_IDS =
    setOf("water_nfs", "water_tap_municipal", "water_bottled_non_carbonated", "water_carbonated_plain")

/** The millilitres of a meal that is a glass of plain water and nothing else; null for any other. */
internal fun plainWaterMl(picked: String?, servingG: Double): Int? = picked?.decodeDish()?.singleOrNull()
    ?.takeIf { it.food.id in PLAIN_WATER_IDS }
    ?.let { Math.round(servingG).toInt() }
    ?.takeIf { it > 0 }

/** Whether a meal of plain water was left at that: nothing typed beside it but the sodium the row states itself. */
internal fun JournalEntry.isNothingButWater(): Boolean =
    calories == 0.0 && proteinG == 0.0 && fatG == 0.0 && carbsG == 0.0 &&
        listOf(caffeineMg, fiberG, sugarG, saturatedFatG, cholesterolMg).all { (it ?: 0.0) == 0.0 }
