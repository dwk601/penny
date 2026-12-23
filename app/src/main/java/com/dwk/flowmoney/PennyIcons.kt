package com.dwk.flowmoney

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp
import java.util.Locale

private fun strokeIcon(pathData: String): ImageVector =
    ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        .addPath(
            pathData = PathParser().parsePathString(pathData).toNodes(),
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ).build()

private fun circle(x: Float, y: Float, radius: Float): String =
    "M${x - radius} ${y}a$radius $radius 0 1 0 ${radius * 2} 0a$radius $radius 0 1 0 ${-radius * 2} 0"

/** The app's single 24px stroke icon family. */
internal object PennyIcons {
    val Home by lazy { strokeIcon("M4 11l8-7 8 7v8a1 1 0 0 1-1 1h-4v-6H9v6H5a1 1 0 0 1-1-1z") }
    val Activity by lazy { strokeIcon("M5 3v18l3.5-2 3.5 2 3.5-2 3.5 2V3zM9 8h6M9 12.5h6") }
    val Budgets by lazy { strokeIcon("M11 4a8.5 8.5 0 1 0 9 9h-9zM15 3.5A7 7 0 0 1 20.5 9H15z") }
    val Insights by lazy { strokeIcon("M5 20v-6M12 20V4M19 20V10") }
    val Add by lazy { strokeIcon("M12 5v14M5 12h14") }
    val Remove by lazy { strokeIcon("M5 12h14") }
    val Settings by lazy {
        strokeIcon(
            "M12.22 2h-.44a2 2 0 0 0-2 2v.18a2 2 0 0 1-1 1.73l-.43.25a2 2 0 0 1-2 0l-.15-.08a2 2 0 0 0-2.73.73" +
                "l-.22.38a2 2 0 0 0 .73 2.73l.15.1a2 2 0 0 1 1 1.72v.51a2 2 0 0 1-1 1.74l-.15.09a2 2 0 0 0-.73 2.73" +
                "l.22.38a2 2 0 0 0 2.73.73l.15-.08a2 2 0 0 1 2 0l.43.25a2 2 0 0 1 1 1.73V20a2 2 0 0 0 2 2h.44" +
                "a2 2 0 0 0 2-2v-.18a2 2 0 0 1 1-1.73l.43-.25a2 2 0 0 1 2 0l.15.08a2 2 0 0 0 2.73-.73l.22-.39" +
                "a2 2 0 0 0-.73-2.73l-.15-.08a2 2 0 0 1-1-1.74v-.5a2 2 0 0 1 1-1.74l.15-.09a2 2 0 0 0 .73-2.73" +
                "l-.22-.38a2 2 0 0 0-2.73-.73l-.15.08a2 2 0 0 1-2 0l-.43-.25a2 2 0 0 1-1-1.73V4a2 2 0 0 0-2-2z" +
                circle(12f, 12f, 3f),
        )
    }
    val Tune by lazy { strokeIcon("M4 7h9M19 7h1M4 17h1M11 17h9" + circle(16f, 7f, 2.5f) + circle(8f, 17f, 2.5f)) }
    val Search by lazy { strokeIcon(circle(11f, 11f, 7f) + "M20 20l-4-4") }
    val Close by lazy { strokeIcon("M6 6l12 12M18 6L6 18") }
    val Back by lazy { strokeIcon("M20 12H4M11 5l-7 7 7 7") }
    val Next by lazy { strokeIcon("M9 5l7 7-7 7") }
    val Previous by lazy { strokeIcon("M15 5l-7 7 7 7") }
    val Check by lazy { strokeIcon("M5 12.5l4.5 4.5L19 7.5") }
    val Warning by lazy { strokeIcon("M12 4L2.8 20h18.4zM12 10v4M12 17h.01") }
    val Alert by lazy { strokeIcon(circle(12f, 12f, 9f) + "M12 7v6M12 16.5h.01") }
    val Calendar by lazy {
        strokeIcon("M6.5 5h11A2.5 2.5 0 0 1 20 7.5v10a2.5 2.5 0 0 1-2.5 2.5h-11A2.5 2.5 0 0 1 4 17.5v-10A2.5 2.5 0 0 1 6.5 5zM4 10h16M8.5 3v4M15.5 3v4")
    }
    val Delete by lazy { strokeIcon("M4 7h16M9 7V4h6v3M6.5 7l1 13h9l1-13") }
    val Visible by lazy { strokeIcon("M2.5 12S6 5.5 12 5.5 21.5 12 21.5 12 18 18.5 12 18.5 2.5 12 2.5 12z" + circle(12f, 12f, 2.8f)) }
    val Hidden by lazy {
        strokeIcon("M10 5.7A9.7 9.7 0 0 1 12 5.5c6 0 9.5 6.5 9.5 6.5a16 16 0 0 1-2.7 3.4M6.3 7.2A15.6 15.6 0 0 0 2.5 12S6 18.5 12 18.5a9.5 9.5 0 0 0 4.8-1.3M4 4l16 16")
    }
    val Sync by lazy { strokeIcon("M20 11a8 8 0 0 0-14-4.5L4 9M4 4v5h5M4 13a8 8 0 0 0 14 4.5l2-2.5M20 20v-5h-5") }
    val Backspace by lazy { strokeIcon("M9 5h11a1 1 0 0 1 1 1v12a1 1 0 0 1-1 1H9l-6-7zM12 9.5l5 5M17 9.5l-5 5") }
    val Note by lazy { strokeIcon("M4 20l1-4L16.5 4.5a2 2 0 0 1 3 3L8 19z") }
    val Store by lazy {
        strokeIcon("M4 9l1.5-5h13L20 9M4 9v1a2.7 2.7 0 0 0 5.3 0 2.7 2.7 0 0 0 5.4 0A2.7 2.7 0 0 0 20 10V9zM5.5 13v7h13v-7")
    }
    val Uncategorized by lazy { strokeIcon("M8.5 8.5a3.5 3.5 0 1 1 5 3.2c-1 .5-1.5 1.2-1.5 2.3M12 18h.01") }
    val Place by lazy { strokeIcon("M12 21s7-6 7-11a7 7 0 0 0-14 0c0 5 7 11 7 11z" + circle(12f, 10f, 2.5f)) }
    val Clock by lazy { strokeIcon(circle(12f, 12f, 9f) + "M12 7v5l3.5 2") }
}

private val utensils by lazy {
    strokeIcon("M3 2v7c0 1.1.9 2 2 2h4a2 2 0 0 0 2-2V2M7 2v20M21 15V2a5 5 0 0 0-5 5v6c0 1.1.9 2 2 2h3zm0 0v7")
}
private val giftBox by lazy {
    strokeIcon("M4 11h16v9H4zM3 7h18v4H3zM12 7v13M12 7C10 3 6.5 3.5 7 5.5S10 7 12 7zM12 7c2-4 5.5-3.5 5-1.5S14 7 12 7z")
}
private val key by lazy { strokeIcon(circle(7.5f, 15.5f, 4.5f) + "M11 12l9.5-9.5M16 7l3.5 3.5") }
private val tag by lazy { strokeIcon("M3 4v7.5l9 9 8-8-9-9H3.5zM7.5 8h.01") }

private val categoryIcons: Map<String, Lazy<ImageVector>> =
    mapOf(
        "Food" to lazy { utensils },
        "Groceries" to lazy { strokeIcon("M2.5 10.5h19l-2 8.5a1.5 1.5 0 0 1-1.5 1h-12a1.5 1.5 0 0 1-1.5-1zM8 10.5L10.5 4M16 10.5L13.5 4M9.5 14v3M14.5 14v3") },
        "Restaurants" to lazy { strokeIcon("M3 19h18M4.5 16a7.5 7.5 0 0 1 15 0zM12 8.5V6M10 5.5h4") },
        "Coffee" to lazy { strokeIcon("M5 9h11v6a5 5 0 0 1-5 5h-1a5 5 0 0 1-5-5zM16 10h1.5a2.5 2.5 0 0 1 0 5H16M8 3v3M12 3v3") },
        "Transit" to lazy { strokeIcon("M5.5 18a1.5 1.5 0 0 1-1.5-1.5V6a2 2 0 0 1 2-2h12a2 2 0 0 1 2 2v10.5a1.5 1.5 0 0 1-1.5 1.5zM4 12h16M7 18v2.5M17 18v2.5M8 15h.01M16 15h.01") },
        "Gas" to lazy { strokeIcon("M5 21V5a2 2 0 0 1 2-2h5a2 2 0 0 1 2 2v16M3.5 21h12M5 10h9M14 7h2l3 3v7a1.5 1.5 0 0 1-3 0v-3h-2") },
        "Ride share" to lazy { strokeIcon("M12 11s4-3.2 4-5.5a4 4 0 0 0-8 0C8 7.8 12 11 12 11zM5 19v-2.5l2-3h10l2 3V19zM7 19v2M17 19v2") },
        "Car" to lazy { strokeIcon("M3 17v-4l2.5-6h13l2.5 6v4zM3 13h18M6 17v2.5M18 17v2.5M7 15h.01M17 15h.01") },
        "Parking" to lazy { strokeIcon("M4 4h16v16H4zM9.5 17V7H13a3 3 0 0 1 0 6H9.5") },
        "Rent" to lazy { key },
        "Mortgage" to lazy { strokeIcon("M3 9l9-6 9 6zM5 9v9M10 9v9M14 9v9M19 9v9M3 21h18") },
        "Utilities" to lazy { strokeIcon("M13 2L4 14h7l-1 8 9-12h-7z") },
        "Phone" to lazy { strokeIcon("M5 4h4l1.5 5-2.3 1.5a12 12 0 0 0 5.3 5.3L15 13.5l5 1.5v4a1.5 1.5 0 0 1-1.5 1.5A15 15 0 0 1 3.5 5.5 1.5 1.5 0 0 1 5 4z") },
        "Internet" to lazy { strokeIcon("M2.5 9a14 14 0 0 1 19 0M5.5 12.5a9.5 9.5 0 0 1 13 0M8.5 16a5 5 0 0 1 7 0M12 19.5h.01") },
        "Insurance" to lazy { strokeIcon("M12 3l8 3v6c0 4.5-3.5 7.8-8 9-4.5-1.2-8-4.5-8-9V6zM9 12l2 2 4-4") },
        "Healthcare" to lazy { strokeIcon("M12 20S3 14.5 3 8.7A4.7 4.7 0 0 1 12 6.8a4.7 4.7 0 0 1 9 1.9C21 14.5 12 20 12 20zM12 10v5M9.5 12.5h5") },
        "Pharmacy" to lazy { strokeIcon("M10.5 20.5a5 5 0 0 1-7-7l10-10a5 5 0 0 1 7 7zM8.5 8.5l7 7") },
        "Fitness" to lazy { strokeIcon("M6.5 6v12M17.5 6v12M3.5 9v6M20.5 9v6M6.5 12h11") },
        "Shopping" to lazy { strokeIcon("M5 8h14l1 13H4zM8.5 11V7a3.5 3.5 0 0 1 7 0v4") },
        "Clothing" to lazy { strokeIcon("M8 4L3 7l2 4 2-1v10h10V10l2 1 2-4-5-3a4 4 0 0 1-8 0z") },
        "Home" to lazy { key },
        "Pets" to lazy {
            strokeIcon(
                "M12 12c-2.5 0-5.500 3.500-5.500 5.5a2.500 2.500 0 0 0 2.500 2.500c1.200 0 2-.7 3-.7s1.8.7 3 .7a2.500 2.500 0 0 0 2.500-2.500c0-2-3-5.500-5.500-5.500z" +
                    circle(4.5f, 11f, 1.5f) + circle(8.5f, 5.5f, 1.5f) + circle(15.5f, 5.5f, 1.5f) + circle(19.5f, 11f, 1.5f),
            )
        },
        "Kids" to lazy { strokeIcon(circle(12f, 12f, 9f) + "M9 10h.01M15 10h.01M8.5 14.5a4.5 4.5 0 0 0 7 0") },
        "Entertainment" to lazy { strokeIcon("M3 9a3 3 0 0 1 0 6v3h18v-3a3 3 0 0 1 0-6V6H3zM14 6v2M14 11v2M14 16v2") },
        "Travel" to lazy { strokeIcon("M21 16v-2l-8-5V3.5a1.5 1.5 0 0 0-3 0V9l-8 5v2l8-2.5V19l-2 1.5V22l3.5-1 3.5 1v-1.5L13 19v-5.5z") },
        "Subscriptions" to lazy { strokeIcon("M4 12v-2a4 4 0 0 1 4-4h11M16 3l3 3-3 3M20 12v2a4 4 0 0 1-4 4H5M8 21l-3-3 3-3") },
        "Education" to lazy { strokeIcon("M2 9l10-5 10 5-10 5zM6 11.5V16c0 1.5 2.5 3 6 3s6-1.5 6-3v-4.5M22 9v5") },
        "Gifts" to lazy { giftBox },
        "Charity" to lazy { strokeIcon("M12 20S3 14.5 3 8.7A4.7 4.7 0 0 1 12 6.8a4.7 4.7 0 0 1 9 1.9C21 14.5 12 20 12 20z") },
        "Taxes" to lazy { strokeIcon("M6 3h9l4 4v14H6zM15 3v4h4M9.5 17l6-6M10 11.5h.01M15 16.5h.01") },
        "Fees" to lazy { strokeIcon(circle(12f, 12f, 9f) + "M9 15l6-6M9.5 9.5h.01M14.5 14.5h.01") },
        "Debt" to lazy { strokeIcon("M3 6h18v12H3zM3 10h18M7 14.5h4") },
        "Salary" to lazy { strokeIcon("M5.5 7h13A2.5 2.5 0 0 1 21 9.5v8a2.5 2.5 0 0 1-2.5 2.5h-13A2.5 2.5 0 0 1 3 17.5v-8A2.5 2.5 0 0 1 5.5 7zM8.5 7V4h7v3M3 13h18") },
        "Bonus" to lazy { strokeIcon("M12 3l2.7 5.6 6.1.9-4.4 4.3 1 6.1L12 17l-5.4 2.9 1-6.1-4.4-4.3 6.1-.9z") },
        "Freelance" to lazy { strokeIcon("M5 5h14v10H5zM2 19h20") },
        "Business" to lazy { PennyIcons.Store },
        "Interest" to lazy { strokeIcon("M5 11a7 6 0 0 1 12.5-1.5L20 9v5l-1.8.8L16 17v3h-3v-2h-2v2H8v-3a6 6 0 0 1-3-6zM3 10c0 1 .8 2 2 2M10 8.5h3M16 11.5h.01") },
        "Dividends" to lazy { strokeIcon(circle(9f, 9f, 6f) + "M15.5 9.6a6 6 0 1 1-6 6M9 7v4") },
        "Investments" to lazy { strokeIcon("M3 17l6-6 4 4 8-8M15 7h6v6") },
        "Rental" to lazy { strokeIcon("M5 21V4h9v17M14 9h5v12M3 21h18M8 8h3M8 12h3M8 16h3") },
        "Refund" to lazy { strokeIcon("M9 14L4 9l5-5M4 9h10.5a5.5 5.5 0 0 1 0 11H11") },
        "Reimbursement" to lazy { strokeIcon("M4 12a8 8 0 1 0 2.5-5.8L4 8.5M4 3.5v5h5M14.5 9.5H11a1.25 1.25 0 0 0 0 2.5h2a1.25 1.25 0 0 1 0 2.5H9.5M12 8v1.5M12 14.5V16") },
        "Transfer" to lazy { strokeIcon("M4 8h15M15 4l4 4-4 4M20 16H5M9 12l-4 4 4 4") },
        "Gift" to lazy { giftBox },
        "Sale" to lazy { strokeIcon("M3 6h18v12H3zM6.5 12h.01M17.5 12h.01" + circle(12f, 12f, 2.5f)) },
        "Other" to lazy { tag },
    )

/** Common words for a budget category, by the built-in category whose icon fits them. */
private val iconWords: Map<String, String> =
    mapOf(
        "Food" to "dining,dinner,lunch,breakfast,brunch,meal,eat,snack",
        "Groceries" to "grocery,supermarket,market,produce,household",
        "Restaurants" to "restaurant,takeout,takeaway,delivery,fast food,eating out",
        "Coffee" to "cafe,tea,bakery",
        "Transit" to "transport,transportation,commute,commuting,bus,train,subway,metro,rail,toll",
        "Gas" to "fuel,petrol,gasoline",
        "Ride share" to "rideshare,taxi,cab,uber,lyft",
        "Car" to "auto,automobile,vehicle,automotive,mechanic,car wash",
        "Rent" to "housing",
        "Mortgage" to "bank,banking,hoa",
        "Utilities" to "utility,electricity,electric,electrical,energy,power,water,sewer,heating,trash,bill",
        "Phone" to "mobile,cell,cellphone,telephone",
        "Internet" to "wifi,broadband,cable",
        "Healthcare" to "health,medical,doctor,dentist,dental,vision,hospital,clinic,therapy,wellness",
        "Pharmacy" to "medicine,medication,prescription,drugstore,vitamin,supplement",
        "Fitness" to "gym,sport,exercise,workout,yoga",
        "Shopping" to "shop,store,amazon,electronic,beauty,cosmetic,personal care,haircut,hair,salon",
        "Clothing" to "clothes,apparel,shoe,fashion,laundry",
        "Home" to "house,furniture,garden,gardening,hardware,home improvement,maintenance,repair,cleaning",
        "Pets" to "pet,pet food,pet care,vet,veterinary,dog,cat",
        "Kids" to "kid,child,children,childcare,daycare,baby,family,babysitter,babysitting,toy",
        "Entertainment" to "leisure,fun,movie,cinema,concert,event,ticket,game,gaming,hobby,music,recreation,streaming",
        "Travel" to "trip,vacation,holiday,flight,airline,airfare,hotel,lodging",
        "Subscriptions" to "subscription,membership,software,app",
        "Education" to "school,tuition,college,university,course,class,book,learning,student",
        "Gifts" to "gift,present,birthday,wedding",
        "Charity" to "donation,donate,giving,church,tithe",
        "Taxes" to "tax",
        "Fees" to "fee,charge,fine,penalty",
        "Debt" to "loan,credit card,credit",
        "Salary" to "paycheck,payroll,wage,pay,income,work,job",
        "Bonus" to "reward,cashback,prize",
        "Freelance" to "consulting,contract,side hustle,gig",
        "Business" to "office",
        "Dividends" to "dividend",
        "Investments" to "investment,investing,stock,brokerage,crypto,retirement,saving",
        "Refund" to "return",
        "Reimbursement" to "reimburse",
        "Transfer" to "payment,venmo,zelle",
        "Sale" to "cash,atm,withdrawal,deposit",
    )

private val iconCategoryByWord: Map<String, String> =
    iconWords.flatMap { (category, words) -> words.split(',').map { it to category } }.toMap() +
        categoryIcons.keys.filter { it != "Other" }.associateBy { it.lowercase(Locale.US) }

/** The icon for the whole label, or for its last familiar word, so that "Car insurance" is insurance. */
internal fun categoryIcon(category: String): ImageVector {
    categoryIcons[category]?.let { return it.value }
    val words = category.lowercase(Locale.US).split(NonLetters).filter(String::isNotEmpty)
    val match =
        iconCategoryFor(words.joinToString(" "))
            ?: words.asReversed().firstNotNullOfOrNull(::iconCategoryFor)
    return match?.let(categoryIcons::getValue)?.value ?: tag
}

private val NonLetters = Regex("[^\\p{L}]+")

private fun iconCategoryFor(word: String): String? =
    sequenceOf(word, word + "s", word.removeSuffix("s"), word.removeSuffix("es"), word.removeSuffix("ies") + "y")
        .firstNotNullOfOrNull(iconCategoryByWord::get)
