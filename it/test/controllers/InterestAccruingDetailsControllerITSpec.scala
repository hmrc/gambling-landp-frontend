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

class InterestAccruingDetailsControllerITSpec
  extends AnyFreeSpec
    with Matchers
    with OptionValues
    with WireMockSupport
    with ScalaFutures
    with IntegrationPatience {

  private val regime    = "gbd"
  private val regNumber = "XWM00003102200"

  private val interestAccruingJson =
    s"""
       |{
       |  "periodStartDate": "2024-01-01",
       |  "periodEndDate": "2024-12-31",
       |  "total": 123.45,
       |  "totalRecords": 1,
       |  "items": [
       |    {
       |      "descriptionCode": 2650,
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
       |  "total": 123.45,
       |  "totalRecords": 25,
       |  "items": [
       |    {
       |      "descriptionCode": 2650,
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

  private def stubInterestAccruing(
                                    regime: String,
                                    regNumber: String,
                                    responseJson: String,
                                    page: Int = pageNo
                                  ): Unit =
    stubFor(
      get(
        urlEqualTo(
          s"/gambling/interest-accruing-details/$regime/$regNumber?pageSize=$pageSize&pageNo=$page"
        )
      ).willReturn(okJson(responseJson))
    )

  private val url =
    routes.InterestAccruingDetailsController.onPageLoad().url

  "InterestAccruingDetailsController" - {

    "successful page load" - {

      "must render the interest accruing details page" in {
        val app = buildApp()
        stubInterestAccruing(regime, regNumber, interestAccruingJson)

        running(app) {
          val request = FakeRequest(GET, url)
            .withSession(
              SessionKeys.regime    -> regime,
              SessionKeys.regNumber -> regNumber
            )

          val result = route(app, request).value

          status(result) mustEqual OK
          contentAsString(result) must include("govuk-table")
        }
      }

      "must render pagination when there are multiple pages" in {
        val app = buildApp()
        stubInterestAccruing(regime, regNumber, multiPageJson)

        running(app) {
          val request = FakeRequest(GET, url)
            .withSession(
              SessionKeys.regime    -> regime,
              SessionKeys.regNumber -> regNumber
            )

          val result = route(app, request).value
          val body   = contentAsString(result)

          status(result) mustEqual OK
          body must include("govuk-pagination")
        }
      }

      "must not render pagination when there is only one page" in {
        val app = buildApp()
        stubInterestAccruing(regime, regNumber, interestAccruingJson)

        running(app) {
          val request = FakeRequest(GET, url)
            .withSession(
              SessionKeys.regime    -> regime,
              SessionKeys.regNumber -> regNumber
            )

          val result = route(app, request).value
          val body   = contentAsString(result)

          status(result) mustEqual OK
          body must not include "govuk-pagination"
        }
      }

      "must redirect to the last page when pageNo exceeds totalPages" in {
        val app = buildApp()
        stubInterestAccruing(regime, regNumber, multiPageJson, page = 99)

        running(app) {
          val request = FakeRequest(
            GET,
            routes.InterestAccruingDetailsController
              .onPageLoad(pageSize, 99)
              .url
          ).withSession(
            SessionKeys.regime    -> regime,
            SessionKeys.regNumber -> regNumber
          )

          val result = route(app, request).value

          status(result) mustEqual SEE_OTHER

          redirectLocation(result).value mustEqual
            routes.InterestAccruingDetailsController
              .onPageLoad(pageSize, 3)
              .url
        }
      }

      "must redirect to the parent page when the backend returns no items" in {
        val app = buildApp()
        stubInterestAccruing(regime, regNumber, emptyJson)

        running(app) {
          val request = FakeRequest(GET, url)
            .withSession(
              SessionKeys.regime    -> regime,
              SessionKeys.regNumber -> regNumber
            )

          val result = route(app, request).value

          status(result) mustEqual SEE_OTHER

          redirectLocation(result).value mustEqual
            routes.InterestBreakdownController.onPageLoad().url
        }
      }
    }

    "regime handling" - {

      Seq("gbd", "pbd", "rgd", "mgd").foreach { code =>

        s"must pass regime code '$code' through to the backend" in {
          stubInterestAccruing(code, regNumber, interestAccruingJson)

          val app = buildApp()

          running(app) {
            val request = FakeRequest(GET, url)
              .withSession(
                SessionKeys.regime    -> code,
                SessionKeys.regNumber -> regNumber
              )

            val result = route(app, request).value

            status(result) mustEqual OK

            verify(
              1,
              getRequestedFor(
                urlEqualTo(
                  s"/gambling/interest-accruing-details/$code/$regNumber?pageSize=$pageSize&pageNo=$pageNo"
                )
              )
            )
          }
        }
      }

      "must pass the registration number through to the backend unchanged" in {
        val otherRegNumber = "XWM00003102999"

        stubInterestAccruing(
          regime,
          otherRegNumber,
          interestAccruingJson
        )

        val app = buildApp()

        running(app) {
          val request = FakeRequest(GET, url)
            .withSession(
              SessionKeys.regime    -> regime,
              SessionKeys.regNumber -> otherRegNumber
            )

          val result = route(app, request).value

          status(result) mustEqual OK

          verify(
            1,
            getRequestedFor(
              urlEqualTo(
                s"/gambling/interest-accruing-details/$regime/$otherRegNumber?pageSize=$pageSize&pageNo=$pageNo"
              )
            )
          )
        }
      }
    }
  }
}
