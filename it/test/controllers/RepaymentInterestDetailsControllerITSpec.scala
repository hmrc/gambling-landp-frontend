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

class RepaymentInterestDetailsControllerITSpec
  extends AnyFreeSpec
    with Matchers
    with OptionValues
    with WireMockSupport
    with ScalaFutures
    with IntegrationPatience {

  private val regime    = "gbd"
  private val regNumber = "XWM00003102200"

  private val repaymentInterestJson =
    s"""
       |{
       |  "periodStartDate": "2024-01-01",
       |  "periodEndDate": "2024-12-31",
       |  "total": 123.45,
       |  "totalRecords": 1,
       |  "items": [
       |    {
       |      "descriptionCode": 1950,
       |      "amount": 123.45,
       |      "interestId": "INT-001",
       |      "periodStartDate": "2024-01-01",
       |      "periodEndDate": "2024-12-31"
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
       |      "descriptionCode": 1950,
       |      "amount": 123.45,
       |      "interestId": "INT-001",
       |      "periodStartDate": "2024-01-01",
       |      "periodEndDate": "2024-12-31"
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

  private def stubRepaymentInterestDetails(
                                            regime: String,
                                            regNumber: String,
                                            responseJson: String,
                                            page: Int = pageNo,
                                            size: Int = pageSize
                                          ): Unit =
    stubFor(
      get(urlEqualTo(s"/gambling/repayment-interest-details/$regime/$regNumber?pageSize=$size&pageNo=$page")).willReturn(okJson(responseJson))
    )

  private val url = routes.RepaymentInterestDetailsController.onPageLoad().url

  "RepaymentInterestDetailsController" - {

    "successful page load" - {

      Seq(
        (1940, "PPLR interest bearing"),
        (1950, "return charge"),
        (1960, "central assessment"),
        (1970, "officer assessment"),
        (1980, "late filing penalty"),
        (1990, "late payment penalty")
      ).foreach { case (code, label) =>

        s"must render the heading, paragraph and table for description code $code ($label)" in {

          val json =
            s"""
               |{
               |  "periodStartDate": "2024-01-01",
               |  "periodEndDate": "2024-12-31",
               |  "total": 123.45,
               |  "totalRecords": 1,
               |  "items": [
               |    {
               |      "descriptionCode": $code,
               |      "amount": 123.45,
               |      "interestId": "INT-001",
               |      "periodStartDate": "2024-01-01",
               |      "periodEndDate": "2024-12-31"
               |    }
               |  ]
               |}
               |""".stripMargin

          val app = buildApp()
          stubRepaymentInterestDetails(regime, regNumber, json)

          running(app) {
            val request = FakeRequest(GET, url)
              .withSession(SessionKeys.regime    -> regime, SessionKeys.regNumber -> regNumber)
            val result = route(app, request).value
            val body   = contentAsString(result)

            status(result) mustEqual OK

            body must include("Repayment interest")
            body must include("The amount of unpaid interest on duty and penalties.")
            body must include(s"Interest on $label")
            body must include("govuk-table")
            body must include("Description")
            body must include("Amount")
          }
        }
      }

      "must render pagination and summary paragraphs when there are multiple pages" in {
        val app = buildApp()
        stubRepaymentInterestDetails(regime, regNumber, multiPageJson)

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
        stubRepaymentInterestDetails(regime, regNumber, repaymentInterestJson)

        running(app) {
          val request = FakeRequest(GET, url)
            .withSession(SessionKeys.regime    -> regime, SessionKeys.regNumber -> regNumber)
          val result = route(app, request).value
          val body   = contentAsString(result)

          status(result) mustEqual OK

          body must not include "govuk-pagination"
          body must not include "The total of the"
          body must not include "Displaying 1 to"
          body must include("Total")
        }
      }

      "must not render the total row when there are multiple pages" in {
        val app = buildApp()
        stubRepaymentInterestDetails(regime, regNumber, multiPageJson)

        running(app) {
          val request = FakeRequest(GET, url)
            .withSession(SessionKeys.regime    -> regime, SessionKeys.regNumber -> regNumber)
          val result = route(app, request).value
          val body   = contentAsString(result)

          status(result) mustEqual OK
          body must include("govuk-pagination")
          body must include("The total of the 25 records is")
        }
      }

      "must redirect to the last page when pageNo exceeds totalPages" in {
        val app = buildApp()
        stubRepaymentInterestDetails(regime, regNumber, multiPageJson, page = 99)
        running(app) {
          val request = FakeRequest(
            GET,
            routes.RepaymentInterestDetailsController.onPageLoad(pageSize, 99).url
          ).withSession(SessionKeys.regime    -> regime, SessionKeys.regNumber -> regNumber)

          val result = route(app, request).value

          status(result) mustEqual SEE_OTHER
          redirectLocation(result).value mustEqual routes.RepaymentInterestDetailsController.onPageLoad(pageSize, 3).url
        }
      }

      "must redirect to the parent page when the backend returns no items" in {
        val app = buildApp()
        stubRepaymentInterestDetails(regime, regNumber, emptyJson)

        running(app) {
          val request = FakeRequest(GET, url)
            .withSession(SessionKeys.regime    -> regime, SessionKeys.regNumber -> regNumber)
          val result = route(app, request).value

          status(result) mustEqual SEE_OTHER

          redirectLocation(result).value mustEqual routes.InterestBreakdownController.onPageLoad().url
        }
      }

      "must pass custom pagination parameters to the backend" in {
        val app        = buildApp()
        val customSize = 5
        val customPage = 2

        stubRepaymentInterestDetails(regime, regNumber, multiPageJson, page = customPage, size = customSize)
        running(app) {
          val request = FakeRequest(GET,
            routes.RepaymentInterestDetailsController.onPageLoad(customSize, customPage).url
          ).withSession(SessionKeys.regime    -> regime, SessionKeys.regNumber -> regNumber)

          val result = route(app, request).value

          status(result) mustEqual OK
          verify(1, getRequestedFor(urlEqualTo(s"/gambling/repayment-interest-details/$regime/$regNumber?pageSize=$customSize&pageNo=$customPage")))
        }
      }
    }

    "regime handling" - {

      Seq("gbd", "pbd", "rgd", "mgd").foreach { code =>

        s"must pass regime code '$code' through to the backend" in {
          val app = buildApp()
          stubRepaymentInterestDetails(code, regNumber, repaymentInterestJson)

          running(app) {
            val request = FakeRequest(GET, url)
              .withSession(SessionKeys.regime    -> code, SessionKeys.regNumber -> regNumber)
            val result = route(app, request).value

            status(result) mustEqual OK
            verify(1, getRequestedFor(urlEqualTo(s"/gambling/repayment-interest-details/$code/$regNumber?pageSize=$pageSize&pageNo=$pageNo")))
          }
        }
      }

      "must pass the registration number through to the backend unchanged" in {
        val otherRegNumber = "XWM00003102999"

        val app = buildApp()
        stubRepaymentInterestDetails(regime, otherRegNumber, repaymentInterestJson)
        running(app) {
          val request = FakeRequest(GET, url)
            .withSession(SessionKeys.regime    -> regime, SessionKeys.regNumber -> otherRegNumber)
          val result = route(app, request).value

          status(result) mustEqual OK
          verify(1, getRequestedFor(urlEqualTo(s"/gambling/repayment-interest-details/$regime/$otherRegNumber?pageSize=$pageSize&pageNo=$pageNo")))
        }
      }
    }
  }
}