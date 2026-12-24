/*
 * Copyright 2026 HM Revenue & Customs
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package controllers

import com.github.tomakehurst.wiremock.client.WireMock.{get, getRequestedFor, okJson, stubFor, urlEqualTo, verify}
import controllers.actions.{FakeIdentifierAction, IdentifierAction}
import models.SessionKeys
import org.scalatest.OptionValues
import org.scalatest.concurrent.{IntegrationPatience, ScalaFutures}
import org.scalatest.freespec.AnyFreeSpec
import org.scalatest.matchers.must.Matchers
import play.api.inject.bind
import play.api.inject.guice.GuiceApplicationBuilder
import play.api.test.FakeRequest
import play.api.test.Helpers.*
import uk.gov.hmrc.http.test.WireMockSupport

class PaymentsControllerITSpec
  extends AnyFreeSpec
    with Matchers
    with OptionValues
    with WireMockSupport
    with ScalaFutures
    with IntegrationPatience {

  private val regime    = "gbd"
  private val regNumber = "XWM00003102200"

  private val paymentsJson =
    s"""
       |{
       |  "periodStartDate": "2024-01-01",
       |  "periodEndDate": "2024-12-31",
       |  "total": 123.45,
       |  "totalRecords": 1,
       |  "items": [
       |    {
       |      "transactionDate": "2024-04-01",
       |      "descriptionCode": "E",
       |      "amount": 123.45
       |    }
       |  ]
       |}
       |""".stripMargin

  private val multiPageJson =
    s"""
       |{
       |  "periodStartDate": "2024-01-01",
       |  "periodEndDate": "2024-12-31",
       |  "total": 1234.50,
       |  "totalRecords": 25,
       |  "items": [
       |    {
       |      "transactionDate": "2024-04-01",
       |      "descriptionCode": "E",
       |      "amount": 123.45
       |    }
       |  ]
       |}
       |""".stripMargin

  private val emptyJson =
    s"""
       |{
       |  "periodStartDate": null,
       |  "periodEndDate": null,
       |  "total": 0,
       |  "totalRecords": 0,
       |  "items": []
       |}
       |""".stripMargin

  private def buildApp() =
    new GuiceApplicationBuilder()
      .configure(
        "microservice.services.gambling.protocol" -> "http",
        "microservice.services.gambling.host"     -> wireMockHost,
        "microservice.services.gambling.port"     -> wireMockPort,
        "play.http.router"                        -> "app.Routes"
      )
      .overrides(
        bind[IdentifierAction].to[FakeIdentifierAction]
      )
      .build()

  private val pageSize = 10
  private val pageNo   = 1

  private def stubPayments(
                            regime: String,
                            regNumber: String,
                            responseJson: String,
                            page: Int = pageNo,
                            size: Int = pageSize
                          ): Unit =
    stubFor(get(urlEqualTo(s"/gambling/payments/$regime/$regNumber?pageSize=$size&pageNo=$page")).willReturn(okJson(responseJson)))
  private val url = routes.PaymentsController.onPageLoad().url

  "PaymentsController" - {

    "successful page load" - {
      Seq(
        ("E", "Electronic"),
        ("C", "Cheque")
      ).foreach { case (code, label) =>

        s"must render the heading, paragraph and table for payment description $code ($label)" in {

          val json =
            s"""
               |{
               |  "periodStartDate": "2024-01-01",
               |  "periodEndDate": "2024-12-31",
               |  "total": 123.45,
               |  "totalRecords": 1,
               |  "items": [
               |    {
               |      "transactionDate": "2024-04-01",
               |      "descriptionCode": "$code",
               |      "amount": 123.45
               |    }
               |  ]
               |}
               |""".stripMargin

          val app = buildApp()
          stubPayments(regime, regNumber, json)

          running(app) {
            val request = FakeRequest(GET, url)
              .withSession(SessionKeys.regime    -> regime, SessionKeys.regNumber -> regNumber)
            val result = route(app, request).value
            val body   = contentAsString(result)

            status(result) mustEqual OK

            body must include("Payments")
            body must include("Payments you have made to HMRC.")
            body must include(label)
            body must include("govuk-table")
            body must include("Transaction date")
            body must include("Description")
            body must include("Amount")
          }
        }
      }

      "must render pagination and summary paragraphs when there are multiple pages" in {
        val app = buildApp()
        stubPayments(regime, regNumber, multiPageJson)

        running(app) {
          val request = FakeRequest(GET, url)
            .withSession(SessionKeys.regime    -> regime, SessionKeys.regNumber -> regNumber)
          val result = route(app, request).value
          val body   = contentAsString(result)

          status(result) mustEqual OK

          body must include("govuk-pagination")
          body must include("The total of the 25 records is")
          body must include("Displaying 1 to 10 of 25 records")
        }
      }

      "must not render pagination when there is only one page" in {
        val app = buildApp()
        stubPayments(regime, regNumber, paymentsJson)

        running(app) {
          val request = FakeRequest(GET, url)
            .withSession(SessionKeys.regime    -> regime, SessionKeys.regNumber -> regNumber)
          val result = route(app, request).value
          val body   = contentAsString(result)

          status(result) mustEqual OK

          body must not include "govuk-pagination"
          body must not include "The total of the"
          body must not include "Displaying 1 to"
        }
      }

      "must render the empty page when the backend returns no payments" in {
        val app = buildApp()
        stubPayments(regime, regNumber, emptyJson)

        running(app) {
          val request = FakeRequest(GET, url)
            .withSession(SessionKeys.regime    -> regime, SessionKeys.regNumber -> regNumber)
          val result = route(app, request).value
          val body   = contentAsString(result)

          status(result) mustEqual OK

          body must include("Payments")
          body must include("You have not made any payments to HMRC.")
          body must not include "govuk-pagination"
        }
      }

      "must redirect to the last page when pageNo exceeds totalPages" in {
        val app = buildApp()
        stubPayments(regime, regNumber, multiPageJson, page = 99)

        running(app) {
          val request = FakeRequest(
            GET,
            routes.PaymentsController.onPageLoad(pageSize, 99).url
          ).withSession(SessionKeys.regime    -> regime, SessionKeys.regNumber -> regNumber)

          val result = route(app, request).value

          status(result) mustEqual SEE_OTHER
          redirectLocation(result).value mustEqual routes.PaymentsController.onPageLoad(pageSize, 3).url
        }
      }

      "must pass custom pagination parameters to the backend" in {
        val app        = buildApp()
        val customSize = 5
        val customPage = 2

        stubPayments(regime, regNumber, multiPageJson, page = customPage, size = customSize)
        running(app) {
          val request = FakeRequest(
            GET,
            routes.PaymentsController
              .onPageLoad(customSize, customPage)
              .url
          ).withSession(SessionKeys.regime    -> regime, SessionKeys.regNumber -> regNumber)

          val result = route(app, request).value

          status(result) mustEqual OK
          verify(1, getRequestedFor(urlEqualTo(s"/gambling/payments/$regime/$regNumber?pageSize=$customSize&pageNo=$customPage")))
        }
      }
    }

    "regime handling" - {

      Seq("gbd", "pbd", "rgd", "mgd").foreach { code =>

        s"must pass regime code '$code' through to the backend" in {
          stubPayments(code, regNumber, paymentsJson)

          val app = buildApp()
          running(app) {
            val request = FakeRequest(GET, url)
              .withSession(SessionKeys.regime    -> code, SessionKeys.regNumber -> regNumber)
            val result = route(app, request).value

            status(result) mustEqual OK
            verify(1, getRequestedFor(urlEqualTo(s"/gambling/payments/$code/$regNumber?pageSize=$pageSize&pageNo=$pageNo")))
          }
        }
      }

      "must pass the registration number through to the backend unchanged" in {
        val otherRegNumber = "XWM00003102999"

        stubPayments(regime, otherRegNumber, paymentsJson)
        val app = buildApp()
        running(app) {
          val request = FakeRequest(GET, url)
            .withSession(SessionKeys.regime    -> regime, SessionKeys.regNumber -> otherRegNumber)
          val result = route(app, request).value

          status(result) mustEqual OK
          verify(1, getRequestedFor(urlEqualTo(s"/gambling/payments/$regime/$otherRegNumber?pageSize=$pageSize&pageNo=$pageNo")))
        }
      }
    }
  }
}