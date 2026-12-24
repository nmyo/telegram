package org.telegram.ui.Components.Premium;

import com.android.billingclient.api.ProductDetails;

import org.telegram.messenger.BillingController;
import org.telegram.messenger.BuildVars;
import org.telegram.tgnet.TLRPC;

public final class GiftPremiumBottomSheet {
    private GiftPremiumBottomSheet() {}

    public final static class GiftTier {

        public final TLRPC.TL_premiumGiftOption giftOption;
        public final TLRPC.TL_premiumGiftCodeOption giftCodeOption;
        public final TLRPC.TL_premiumGiftOption starsOption;
        public final TLRPC.TL_premiumGiftCodeOption starsCodeOption;
        private int discount;
        private long pricePerMonth;

        private long pricePerMonthRegular;
        public ProductDetails googlePlayProductDetails;

        public int yOffset;

        public GiftTier(TLRPC.TL_premiumGiftOption giftOption, Object starsOption) {
            this.giftOption = giftOption;
            this.giftCodeOption = null;
            this.starsOption = starsOption instanceof TLRPC.TL_premiumGiftOption ? (TLRPC.TL_premiumGiftOption) starsOption : null;
            this.starsCodeOption = starsOption instanceof TLRPC.TL_premiumGiftCodeOption ? (TLRPC.TL_premiumGiftCodeOption) starsOption : null;
        }
        public GiftTier(TLRPC.TL_premiumGiftCodeOption giftCodeOption, Object starsOption) {
            this.giftOption = null;
            this.giftCodeOption = giftCodeOption;
            this.starsOption = starsOption instanceof TLRPC.TL_premiumGiftOption ? (TLRPC.TL_premiumGiftOption) starsOption : null;
            this.starsCodeOption = starsOption instanceof TLRPC.TL_premiumGiftCodeOption ? (TLRPC.TL_premiumGiftCodeOption) starsOption : null;
        }

        public ProductDetails getGooglePlayProductDetails() {
            return googlePlayProductDetails;
        }

        public void setGooglePlayProductDetails(ProductDetails googlePlayProductDetails) {
            this.googlePlayProductDetails = googlePlayProductDetails;
        }

        public void setPricePerMonthRegular(long pricePerMonthRegular) {
            this.pricePerMonthRegular = pricePerMonthRegular;
        }

        public String getStoreProduct() {
            if (giftOption != null) return giftOption.store_product;
            if (giftCodeOption != null) return giftCodeOption.store_product;
            return null;
        }

        public int getMonths() {
            if (giftOption != null) return giftOption.months;
            if (giftCodeOption != null) return giftCodeOption.months;
            return 1;
        }

        public int getDiscount() {
            if (discount == 0) {
                if (getPricePerMonth() == 0) {
                    return 0;
                }

                if (pricePerMonthRegular != 0) {
                    discount = (int) ((1.0 - getPricePerMonth() / (double) pricePerMonthRegular) * 100);

                    if (discount == 0) {
                        discount = -1;
                    }
                }
            }
            return discount;
        }

        public long getPricePerMonth() {
            if (pricePerMonth == 0) {
                long price = getPrice();
                if (price != 0) {
                    pricePerMonth = price / getMonths();
                }
            }
            return pricePerMonth;
        }

        public String getFormattedPricePerMonth() {
            if (BuildVars.useInvoiceBilling() || giftOption != null && giftOption.store_product == null || giftCodeOption != null && giftCodeOption.store_product == null) {
                return BillingController.getInstance().formatCurrency(getPricePerMonth(), getCurrency());
            }

            return googlePlayProductDetails == null ? "" : BillingController.getInstance().formatCurrency(getPricePerMonth(), getCurrency(), 6);
        }

        public String getFormattedPrice() {
            if (BuildVars.useInvoiceBilling() || giftOption != null && giftOption.store_product == null || giftCodeOption != null && giftCodeOption.store_product == null) {
                return BillingController.getInstance().formatCurrency(getPrice(), getCurrency());
            }

            return googlePlayProductDetails == null ? "" : BillingController.getInstance().formatCurrency(getPrice(), getCurrency(), 6);
        }

        public long getPrice() {
            if (giftOption != null) {
                if (BuildVars.useInvoiceBilling() || giftOption.store_product == null) {
                    return giftOption.amount;
                }
            } else if (giftCodeOption != null) {
                if (BuildVars.useInvoiceBilling() || giftCodeOption.store_product == null) {
                    return giftCodeOption.amount;
                }
            }
            return googlePlayProductDetails == null ? 0 : googlePlayProductDetails.getOneTimePurchaseOfferDetails().getPriceAmountMicros();
        }

        public String getCurrency() {
            if (giftOption != null) {
                if (BuildVars.useInvoiceBilling() || giftOption.store_product == null) {
                    return giftOption.currency;
                }
            } else if (giftCodeOption != null) {
                if (BuildVars.useInvoiceBilling() || giftCodeOption.store_product == null) {
                    return giftCodeOption.currency;
                }
            }
            return googlePlayProductDetails == null ? "" : googlePlayProductDetails.getOneTimePurchaseOfferDetails().getPriceCurrencyCode();
        }

        public Object getStarsOption() {
            if (starsOption != null) return starsOption;
            if (starsCodeOption != null) return starsCodeOption;
            return null;
        }

        public boolean isStarsPaymentAvailable() {
            return starsOption != null || starsCodeOption != null;
        }

        public long getStarsPrice() {
            if (starsOption != null) {
                return starsOption.amount;
            }
            if (starsCodeOption != null) {
                return starsCodeOption.amount;
            }
            return 0;
        }
    }
}
