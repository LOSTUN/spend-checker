package com.spendchecker.app.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.automirrored.outlined.TrendingUp
import androidx.compose.material.icons.outlined.AccountBalance
import androidx.compose.material.icons.outlined.AccountBalanceWallet
import androidx.compose.material.icons.outlined.Autorenew
import androidx.compose.material.icons.outlined.CreditCard
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material.icons.outlined.Flight
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.LocalAtm
import androidx.compose.material.icons.outlined.LocalGroceryStore
import androidx.compose.material.icons.outlined.LocalHospital
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.Payments
import androidx.compose.material.icons.outlined.QrCode2
import androidx.compose.material.icons.outlined.QuestionMark
import androidx.compose.material.icons.outlined.Restaurant
import androidx.compose.material.icons.outlined.School
import androidx.compose.material.icons.outlined.ShoppingBag
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.ui.graphics.vector.ImageVector
import com.spendchecker.core.model.PaymentMode

/** Category icon names come from DefaultCategories (Material icon names). */
internal fun categoryIcon(name: String?): ImageVector = when (name) {
    "restaurant" -> Icons.Outlined.Restaurant
    "local_grocery_store" -> Icons.Outlined.LocalGroceryStore
    "shopping_bag" -> Icons.Outlined.ShoppingBag
    "directions_car" -> Icons.Outlined.DirectionsCar
    "flight" -> Icons.Outlined.Flight
    "receipt_long" -> Icons.AutoMirrored.Outlined.ReceiptLong
    "movie" -> Icons.Outlined.Movie
    "local_hospital" -> Icons.Outlined.LocalHospital
    "home" -> Icons.Outlined.Home
    "school" -> Icons.Outlined.School
    "trending_up" -> Icons.AutoMirrored.Outlined.TrendingUp
    "payments" -> Icons.Outlined.Payments
    "swap_horiz" -> Icons.Outlined.SwapHoriz
    "account_balance_wallet" -> Icons.Outlined.AccountBalanceWallet
    else -> Icons.Outlined.QuestionMark
}

internal fun modeIcon(mode: PaymentMode): ImageVector = when (mode) {
    PaymentMode.CREDIT_CARD, PaymentMode.DEBIT_CARD, PaymentMode.CARD -> Icons.Outlined.CreditCard
    PaymentMode.UPI -> Icons.Outlined.QrCode2
    PaymentMode.NET_BANKING, PaymentMode.OTHER -> Icons.Outlined.AccountBalance
    PaymentMode.ATM_CASH -> Icons.Outlined.LocalAtm
    PaymentMode.AUTOPAY -> Icons.Outlined.Autorenew
}
