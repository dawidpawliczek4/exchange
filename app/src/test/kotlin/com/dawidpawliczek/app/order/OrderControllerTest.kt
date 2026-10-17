package com.dawidpawliczek.app.order

import com.dawidpawliczek.app.TestcontainersConfiguration
import com.dawidpawliczek.app.auth.JwtService
import com.dawidpawliczek.app.auth.user.User
import com.dawidpawliczek.app.order.adapter.inbound.dto.DepositRequest
import com.dawidpawliczek.app.order.adapter.inbound.dto.DepositResponse
import com.dawidpawliczek.app.order.adapter.inbound.dto.OrderRequest
import com.dawidpawliczek.app.order.adapter.inbound.dto.PlaceOrderResponse
import com.dawidpawliczek.app.order.application.port.outbound.OrderCommandPublisher
import com.dawidpawliczek.app.order.application.service.ClientOrderIds
import com.dawidpawliczek.contracts.Asset
import com.dawidpawliczek.contracts.Side
import com.dawidpawliczek.contracts.command.CancelOrderCommand
import com.dawidpawliczek.contracts.command.DepositCommand
import com.dawidpawliczek.contracts.command.PlaceOrderCommand
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.web.servlet.client.RestTestClient

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class OrderControllerTest {
    @Autowired
    lateinit var client: RestTestClient

    @Autowired
    lateinit var jwtService: JwtService

    @MockitoBean
    lateinit var publisher: OrderCommandPublisher

    @Test
    fun publishesCommandWithProvidedClientOrderIdAndEchoesIt() {
        client
            .post()
            .uri("/order")
            .header("Authorization", "Bearer ${tokenFor(42L)}")
            .body(OrderRequest(Side.BUY, 100, false, 1, clientOrderId = 1001))
            .exchange()
            .expectStatus()
            .isAccepted()
            .expectBody(PlaceOrderResponse::class.java)
            .isEqualTo(PlaceOrderResponse(1001))

        verify(publisher).publish(PlaceOrderCommand(42, 1001, Side.BUY, 100, false, 1))
    }

    @Test
    fun generatesClientOrderIdWhenAbsent() {
        val response =
            client
                .post()
                .uri("/order")
                .header("Authorization", "Bearer ${tokenFor(42L)}")
                .body(OrderRequest(Side.BUY, 100, false, 1))
                .exchange()
                .expectStatus()
                .isAccepted()
                .expectBody(PlaceOrderResponse::class.java)
                .returnResult()
                .responseBody!!

        assertTrue(response.clientOrderId in 1 until ClientOrderIds.MAX_EXCLUSIVE)
        verify(publisher).publish(PlaceOrderCommand(42, response.clientOrderId, Side.BUY, 100, false, 1))
    }

    @Test
    fun rejectsNonPositiveClientOrderId() {
        client
            .post()
            .uri("/order")
            .header("Authorization", "Bearer ${tokenFor(42L)}")
            .body(OrderRequest(Side.BUY, 100, false, 1, clientOrderId = 0))
            .exchange()
            .expectStatus()
            .isBadRequest()

        verifyNoInteractions(publisher)
    }

    @Test
    fun rejectsInvalidRequest() {
        client
            .post()
            .uri("/order")
            .header("Authorization", "Bearer ${tokenFor(42L)}")
            .body(OrderRequest(Side.BUY, -1, false, 0))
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
            .body(OrderRequest(Side.BUY, 100, false, 1))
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
            .uri("/order/deposit")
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
                .uri("/order/deposit")
                .header("Authorization", "Bearer ${tokenFor(42L)}")
                .body(DepositRequest(Asset.QUOTE, 1000))
                .exchange()
                .expectStatus()
                .isAccepted()
                .expectBody(DepositResponse::class.java)
                .returnResult()
                .responseBody!!

        assertTrue(response.clientDepositId in 1 until ClientOrderIds.MAX_EXCLUSIVE)
        verify(publisher).publish(DepositCommand(42, response.clientDepositId, Asset.QUOTE, 1000))
    }

    @Test
    fun rejectsNonPositiveClientDepositId() {
        client
            .post()
            .uri("/order/deposit")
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
            .uri("/order/deposit")
            .header("Authorization", "Bearer ${tokenFor(42L)}")
            .body(DepositRequest(Asset.BASE, 0))
            .exchange()
            .expectStatus()
            .isBadRequest()

        verifyNoInteractions(publisher)
    }

    @Test
    fun rejectsDepositOfUnknownAsset() {
        client
            .post()
            .uri("/order/deposit")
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
            .uri("/order/deposit")
            .body(DepositRequest(Asset.QUOTE, 1000))
            .exchange()
            .expectStatus()
            .isUnauthorized()

        verifyNoInteractions(publisher)
    }

    private fun tokenFor(userId: Long) = jwtService.issueAccessToken(User(id = userId))
}
