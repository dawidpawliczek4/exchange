package com.dawidpawliczek.app.command

import com.dawidpawliczek.app.TestcontainersConfiguration
import com.dawidpawliczek.app.auth.JwtService
import com.dawidpawliczek.app.auth.user.User
import com.dawidpawliczek.app.command.publisher.CommandPublisher
import com.dawidpawliczek.app.command.service.ClientIds
import com.dawidpawliczek.app.command.service.CommandService
import com.dawidpawliczek.app.command.structures.DepositRequest
import com.dawidpawliczek.app.command.structures.DepositResponse
import com.dawidpawliczek.app.command.structures.PlaceOrderRequest
import com.dawidpawliczek.app.command.structures.PlaceOrderResponse
import com.dawidpawliczek.contracts.Asset
import com.dawidpawliczek.contracts.SelfTradePrevention
import com.dawidpawliczek.contracts.Side
import com.dawidpawliczek.contracts.command.CancelOrderCommand
import com.dawidpawliczek.contracts.command.DepositCommand
import com.dawidpawliczek.contracts.command.PlaceOrderCommand
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.client.RestTestClient

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class CommandControllerTest {
    @Autowired
    lateinit var client: RestTestClient

    @Autowired
    lateinit var jwtService: JwtService

    @MockitoBean
    lateinit var publisher: CommandPublisher

    @Test
    fun publishesCommandWithProvidedClientOrderIdAndEchoesIt() {
        client
            .post()
            .uri("/order")
            .header("Authorization", "Bearer ${tokenFor(42L)}")
            .body(PlaceOrderRequest(Side.BUY, 100, false, 1, clientOrderId = 1001))
            .exchange()
            .expectStatus()
            .isAccepted()
            .expectBody(PlaceOrderResponse::class.java)
            .isEqualTo(PlaceOrderResponse(1001))

        verify(publisher).publish(PlaceOrderCommand(42, 1001, Side.BUY, 100, false, 1, SelfTradePrevention.CANCEL_MAKER))
    }

    @Test
    fun generatesClientOrderIdWhenAbsent() {
        val response =
            client
                .post()
                .uri("/order")
                .header("Authorization", "Bearer ${tokenFor(42L)}")
                .body(PlaceOrderRequest(Side.BUY, 100, false, 1))
                .exchange()
                .expectStatus()
                .isAccepted()
                .expectBody(PlaceOrderResponse::class.java)
                .returnResult()
                .responseBody!!

        assertTrue(response.clientOrderId in 1 until ClientIds.MAX_EXCLUSIVE)
        verify(publisher).publish(PlaceOrderCommand(42, response.clientOrderId, Side.BUY, 100, false, 1, SelfTradePrevention.CANCEL_MAKER))
    }

    @ParameterizedTest
    @EnumSource(SelfTradePrevention::class)
    fun publishesTheRequestedSelfTradePrevention(mode: SelfTradePrevention) {
        client
            .post()
            .uri("/order")
            .header("Authorization", "Bearer ${tokenFor(42L)}")
            .body(PlaceOrderRequest(Side.BUY, 100, false, 1, clientOrderId = 1001, selfTradePrevention = mode))
            .exchange()
            .expectStatus()
            .isAccepted()

        verify(publisher).publish(PlaceOrderCommand(42, 1001, Side.BUY, 100, false, 1, mode))
    }

    @Test
    fun defaultsToCancellingTheRestingOrderWhenSelfTradePreventionIsAbsent() {
        client
            .post()
            .uri("/order")
            .header("Authorization", "Bearer ${tokenFor(42L)}")
            .body(mapOf("side" to "BUY", "price" to 100, "market" to false, "quantity" to 1, "clientOrderId" to 1001))
            .exchange()
            .expectStatus()
            .isAccepted()

        verify(publisher).publish(PlaceOrderCommand(42, 1001, Side.BUY, 100, false, 1, SelfTradePrevention.CANCEL_MAKER))
    }

    @Test
    fun rejectsUnknownSelfTradePrevention() {
        client
            .post()
            .uri("/order")
            .header("Authorization", "Bearer ${tokenFor(42L)}")
            .body(mapOf("side" to "BUY", "price" to 100, "market" to false, "quantity" to 1, "selfTradePrevention" to "NONE"))
            .exchange()
            .expectStatus()
            .isBadRequest()

        verifyNoInteractions(publisher)
    }

    @Test
    fun rejectsNonPositiveClientOrderId() {
        client
            .post()
            .uri("/order")
            .header("Authorization", "Bearer ${tokenFor(42L)}")
            .body(PlaceOrderRequest(Side.BUY, 100, false, 1, clientOrderId = 0))
            .exchange()
            .expectStatus()
            .isBadRequest()

        verifyNoInteractions(publisher)
    }

    @Test
    fun publishesMarketOrderWithoutPrice() {
        client
            .post()
            .uri("/order")
            .header("Authorization", "Bearer ${tokenFor(42L)}")
            .body(PlaceOrderRequest(Side.SELL, 0, true, 5, clientOrderId = 1002))
            .exchange()
            .expectStatus()
            .isAccepted()

        verify(publisher).publish(PlaceOrderCommand(42, 1002, Side.SELL, 0, true, 5, SelfTradePrevention.CANCEL_MAKER))
    }

    @Test
    fun rejectsLimitOrderWithoutPrice() {
        client
            .post()
            .uri("/order")
            .header("Authorization", "Bearer ${tokenFor(42L)}")
            .body(PlaceOrderRequest(Side.BUY, 0, false, 5))
            .exchange()
            .expectStatus()
            .isBadRequest()

        verifyNoInteractions(publisher)
    }

    @Test
    fun rejectsOrderMissingRequiredField() {
        client
            .post()
            .uri("/order")
            .header("Authorization", "Bearer ${tokenFor(42L)}")
            .body(mapOf("side" to "BUY", "price" to 100, "quantity" to 1))
            .exchange()
            .expectStatus()
            .isBadRequest()
            .expectHeader()
            .contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)

        verifyNoInteractions(publisher)
    }

    @Test
    fun rejectsInvalidRequest() {
        client
            .post()
            .uri("/order")
            .header("Authorization", "Bearer ${tokenFor(42L)}")
            .body(PlaceOrderRequest(Side.BUY, -1, false, 0))
            .exchange()
            .expectStatus()
            .isBadRequest()

        verifyNoInteractions(publisher)
    }

    @Test
    fun rejectsUnauthenticatedRequest() {
        client
            .post()
            .uri("/order")
            .body(PlaceOrderRequest(Side.BUY, 100, false, 1))
            .exchange()
            .expectStatus()
            .isUnauthorized()

        verifyNoInteractions(publisher)
    }

    @Test
    fun publishesCancelByClientOrderIdForAuthenticatedUser() {
        client
            .delete()
            .uri("/order/7")
            .header("Authorization", "Bearer ${tokenFor(42L)}")
            .exchange()
            .expectStatus()
            .isAccepted()

        verify(publisher).publish(CancelOrderCommand(42, 7))
    }

    @Test
    fun rejectsUnauthenticatedCancel() {
        client
            .delete()
            .uri("/order/7")
            .exchange()
            .expectStatus()
            .isUnauthorized()

        verifyNoInteractions(publisher)
    }

    @Test
    fun publishesDepositWithProvidedClientDepositIdAndEchoesIt() {
        client
            .post()
            .uri("/deposit")
            .header("Authorization", "Bearer ${tokenFor(42L)}")
            .body(DepositRequest(Asset.QUOTE, 1000, clientDepositId = 2001))
            .exchange()
            .expectStatus()
            .isAccepted()
            .expectBody(DepositResponse::class.java)
            .isEqualTo(DepositResponse(2001))

        verify(publisher).publish(DepositCommand(42, 2001, Asset.QUOTE, 1000))
    }

    @Test
    fun generatesClientDepositIdWhenAbsent() {
        val response =
            client
                .post()
                .uri("/deposit")
                .header("Authorization", "Bearer ${tokenFor(42L)}")
                .body(DepositRequest(Asset.QUOTE, 1000))
                .exchange()
                .expectStatus()
                .isAccepted()
                .expectBody(DepositResponse::class.java)
                .returnResult()
                .responseBody!!

        assertTrue(response.clientDepositId in 1 until ClientIds.MAX_EXCLUSIVE)
        verify(publisher).publish(DepositCommand(42, response.clientDepositId, Asset.QUOTE, 1000))
    }

    @Test
    fun rejectsNonPositiveClientDepositId() {
        client
            .post()
            .uri("/deposit")
            .header("Authorization", "Bearer ${tokenFor(42L)}")
            .body(DepositRequest(Asset.QUOTE, 1000, clientDepositId = 0))
            .exchange()
            .expectStatus()
            .isBadRequest()

        verifyNoInteractions(publisher)
    }

    @Test
    fun rejectsNonPositiveDeposit() {
        client
            .post()
            .uri("/deposit")
            .header("Authorization", "Bearer ${tokenFor(42L)}")
            .body(DepositRequest(Asset.BASE, 0))
            .exchange()
            .expectStatus()
            .isBadRequest()

        verifyNoInteractions(publisher)
    }

    @Test
    fun acceptsDepositAtTheLimit() {
        client
            .post()
            .uri("/deposit")
            .header("Authorization", "Bearer ${tokenFor(42L)}")
            .body(DepositRequest(Asset.QUOTE, CommandService.MAX_DEPOSIT, clientDepositId = 2001))
            .exchange()
            .expectStatus()
            .isAccepted()

        verify(publisher).publish(DepositCommand(42, 2001, Asset.QUOTE, CommandService.MAX_DEPOSIT))
    }

    @Test
    fun rejectsDepositAboveTheLimit() {
        client
            .post()
            .uri("/deposit")
            .header("Authorization", "Bearer ${tokenFor(42L)}")
            .body(DepositRequest(Asset.QUOTE, CommandService.MAX_DEPOSIT + 1))
            .exchange()
            .expectStatus()
            .isBadRequest()
            .expectBody()
            .jsonPath("$.detail")
            .isEqualTo("Deposit quantity must be between 1 and 1000000000")

        verifyNoInteractions(publisher)
    }

    @Test
    fun rejectsDepositOfUnknownAsset() {
        client
            .post()
            .uri("/deposit")
            .header("Authorization", "Bearer ${tokenFor(42L)}")
            .body(mapOf("asset" to "GOLD", "quantity" to 1000))
            .exchange()
            .expectStatus()
            .isBadRequest()

        verifyNoInteractions(publisher)
    }

    @Test
    fun rejectsUnauthenticatedDeposit() {
        client
            .post()
            .uri("/deposit")
            .body(DepositRequest(Asset.QUOTE, 1000))
            .exchange()
            .expectStatus()
            .isUnauthorized()

        verifyNoInteractions(publisher)
    }

    private fun tokenFor(userId: Long) = jwtService.issueAccessToken(User(id = userId))
}
