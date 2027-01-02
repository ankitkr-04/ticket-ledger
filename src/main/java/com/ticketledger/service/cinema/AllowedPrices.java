package com.ticketledger.service.cinema;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Map;

import org.springframework.stereotype.Component;

import com.ticketledger.config.properties.BookingProperties;
import com.ticketledger.config.properties.PaymentProperties;
import com.ticketledger.dto.common.Money;

import lombok.RequiredArgsConstructor;

/** What a seat can cost: in the currency of the platform, and an amount that the payment provider can take. */
@Component
@RequiredArgsConstructor
public class AllowedPrices {

    private final BookingProperties bookingProperties;
    private final PaymentProperties paymentProperties;

    public boolean allows(Money price) {
        return price.currency().equals(currency())
                && price.amount().compareTo(paymentProperties.minimumAmount()) >= 0
                && price.amount().compareTo(paymentProperties.maximumAmount()) <= 0
                && price.amount().stripTrailingZeros().scale()
                        <= bookingProperties.currency().getDefaultFractionDigits();
    }

    /** For the answer to somebody whose price is refused. */
    public Map<String, Object> limits() {
        return Map.of(
                "minimum", of(paymentProperties.minimumAmount()),
                "maximum", of(paymentProperties.maximumAmount()));
    }

    /** With two decimals, as the tables keep it. */
    public Money of(BigDecimal amount) {
        return new Money(amount.setScale(2, RoundingMode.UNNECESSARY), currency());
    }

    private String currency() {
        return bookingProperties.currency().getCurrencyCode();
    }
}
