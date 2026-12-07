# Airline icon sources

The icons in `app/src/main/assets/airline-icons.json` are the airlines' trademarks.
Arctern bundles them only to identify the airline on the user's own flights.

Each icon comes from a file on Wikimedia Commons that Commons judged to be in the
public domain because it is not eligible for copyright (simple shapes and text below
the threshold of originality). Arctern is not affiliated with or endorsed by any of
these airlines, and their trademark rights still apply.

Only the symbol is bundled, never the wordmark. `svg/` holds each file exactly as
downloaded from Commons (named by the airline's ICAO code); `build_icons.py` drops the
wordmark and other parts listed in its `CONFIG`, flattens the rest into plain paths
and writes the asset. Where an icon uses a gradient in the original, the asset uses
the gradient's average colour instead ("gradient → solid").

Revision and SHA-1 are those of the file version that was downloaded, as reported by
the Commons API.

| Airline | ICAO / IATA | Commons file | Revision (UTC) | SHA-1 | Licence templates | Changes |
|---|---|---|---|---|---|---|
| American Airlines | AAL / AA | [AA Symbol.svg](https://commons.wikimedia.org/wiki/File:AA_Symbol.svg) | 2026-04-05T18:28:06Z | `afde8b22ed4509ff8cbb15f741cab161ae58e890` | `{{PD-textlogo}}` `{{Trademarked}}` | — |
| Asiana Airlines | AAR / OZ | [Asiana Airlines.svg](https://commons.wikimedia.org/wiki/File:Asiana_Airlines.svg) | 2023-02-18T15:18:08Z | `a7c9fb9475ff954c5702e231a23f69d5167ee2d9` | `{{PD-textlogo}}` `{{TOO-South Korea}}` | wordmark removed |
| Allegiant Air | AAY / G4 | [Allegiant Air logo.svg](https://commons.wikimedia.org/wiki/File:Allegiant_Air_logo.svg) | 2021-10-25T02:05:45Z | `5d45811ae3374de86d82b89c058d2baaf9d6db55` | `{{trademark}}` `{{PD-textlogo}}` | wordmark removed |
| Air Canada | ACA / AC | [Air Canada logo.svg](https://commons.wikimedia.org/wiki/File:Air_Canada_logo.svg) | 2011-11-08T22:06:04Z | `3fb26cb16d1d892b348ff6c4c8b3f6ebac78df89` | `{{TOO-Canada}}` `{{Trademarked}}` `{{PD-textlogo}}` | wordmark removed |
| Air Europa | AEA / UX | [Air Europa.svg](https://commons.wikimedia.org/wiki/File:Air_Europa.svg) | 2011-11-10T09:51:47Z | `dbf2985c83f945ad5678572f93f619e47a8fedc1` | `{{Trademarked}}` `{{PD-textlogo}}` | wordmark removed |
| Aegean Airlines | AEE / A3 | [Aegean Airlines Logo 2020.svg](https://commons.wikimedia.org/wiki/File:Aegean_Airlines_Logo_2020.svg) | 2022-02-19T08:34:08Z | `ac495e8db9377df21e502dffeb93da4fb638e431` | `{{PD-textlogo}}` `{{Trademarked}}` | wordmark removed |
| Ariana Afghan Airlines | AFG / FG | [Ariana Afghan Airlines logo.svg](https://commons.wikimedia.org/wiki/File:Ariana_Afghan_Airlines_logo.svg) | 2019-08-10T16:28:24Z | `6a77b36d5c70ba828d41b821a4a128c175577b21` | `{{PD-textlogo}}` `{{Trademark}}` `{{TOO-Afghanistan}}` | wordmark removed |
| Air France | AFR / AF | [Air France Logo.svg](https://commons.wikimedia.org/wiki/File:Air_France_Logo.svg) | 2020-11-17T16:14:49Z | `2ad009cb38cd7e5a5512d29091097a00348a9884` | `{{PD-textlogo}}` `{{Trademark}}` | wordmark removed |
| Azerbaijan Airlines | AHY / J2 | [Azerbaijan Airlines logo.svg](https://commons.wikimedia.org/wiki/File:Azerbaijan_Airlines_logo.svg) | 2025-11-20T23:53:27Z | `ab3422ccf3c62216e29adf8dd98db1a4ca403307` | `{{PD-shape}}` `{{Trademark}}` | wordmark removed |
| Air India | AIC / AI | [Air India 2023.svg](https://commons.wikimedia.org/wiki/File:Air_India_2023.svg) | 2024-01-27T16:42:28Z | `23a9c932765f1a5c1425b2fc70bce39ba9986625` | `{{PD-textlogo}}` `{{Trademarked}}` | wordmark removed; gradient → solid |
| Akasa Air | AKJ / QP | [Akasa Air logo.svg](https://commons.wikimedia.org/wiki/File:Akasa_Air_logo.svg) | 2021-12-25T21:08:06Z | `26bb49fa92bdd21a01f03f2a47f0e4a2e82414a2` | `{{PD-TextLogo}}` `{{trademarked}}` | wordmark removed |
| Air New Zealand | ANZ / NZ | [Air New Zealand logo.svg](https://commons.wikimedia.org/wiki/File:Air_New_Zealand_logo.svg) | 2019-03-24T06:40:14Z | `b626d14681ccd8bd1b23d5a1931dae7b1a485b4b` | `{{PD-textlogo}}` `{{Trademarked}}` | wordmark removed |
| Arik Air | ARA / W3 | [Arik Air logo.svg](https://commons.wikimedia.org/wiki/File:Arik_Air_logo.svg) | 2025-11-21T04:21:41Z | `c3e9a1fb60ed3435cfb88045118dddf9ca210950` | `{{PD-shape}}` `{{Trademark}}` | wordmark removed |
| LAN COLOMBIA AIRLINES | ARE / 4C | [Latam-logo -v (Indigo).svg](https://commons.wikimedia.org/wiki/File:Latam-logo_-v_(Indigo).svg) | 2015-09-23T16:01:29Z | `2d63b9c5ed294e9f9a451e57f47ab93c9d293f24` | `{{PD-textlogo}}` `{{Trademarked}}` | wordmark removed (same file as `svg/LAN.svg`) |
| Austrian Airlines | AUA / OS | [Austrian Airlines Logo 2018.svg](https://commons.wikimedia.org/wiki/File:Austrian_Airlines_Logo_2018.svg) | 2022-11-19T20:18:10Z | `4ac8cdee34a3db9794abc101bdacf3b994e4958f` | `{{PD-textlogo}}` `{{Trademarked}}` | wordmark removed |
| Azul Brazilian Airlines | AZU / AD | [Logo da Azul Linhas Aéreas Brasileiras.svg](https://commons.wikimedia.org/wiki/File:Logo_da_Azul_Linhas_A%C3%A9reas_Brasileiras.svg) | 2024-01-05T02:02:18Z | `0a295349dfc1d2ee3d7f55e8f684609adee8de52` | `{{PD-textlogo}}` `{{Trademarked}}` `{{TOO-Brazil}}` | wordmark removed; `airlines.json` lists it by IATA code only, ICAO code from Wikipedia |
| Bamboo Airways | BAV / QH | [Bamboo Airways Logo.svg](https://commons.wikimedia.org/wiki/File:Bamboo_Airways_Logo.svg) | 2023-04-14T05:36:14Z | `59c76e1d4fd192b53c0741e1688c9d22b2e16a80` | `{{PD-logo}}` `{{Trademarked}}` | wordmark removed |
| Biman Bangladesh Airlines | BBA / BG | [Biman Airlines logo.svg](https://commons.wikimedia.org/wiki/File:Biman_Airlines_logo.svg) | 2025-11-21T01:30:34Z | `60fc5708c18151d06ceb5c55084718df70a3d757` | `{{PD-shape}}` `{{Trademark}}` | wordmark removed |
| Brussels Airlines | BEL / SN | [Brussels airlines logo 2021.svg](https://commons.wikimedia.org/wiki/File:Brussels_airlines_logo_2021.svg) | 2021-11-18T11:11:48Z | `014e6a001c0855ecdb2923178716afdcbedbc588` | `{{PD-textlogo}}` | wordmark removed |
| Bangkok Airways | BKP / PG | [Bangkok Airways Logo.svg](https://commons.wikimedia.org/wiki/File:Bangkok_Airways_Logo.svg) | 2025-12-21T00:59:17Z | `7f2fe03191b08edbb346c261b17446db816a7e81` | `{{PD-textlogo}}` `{{trademark}}` | wordmark removed |
| TUIfly Nordic | BLX / 6B | [TUIfly Nordic Logo.svg](https://commons.wikimedia.org/wiki/File:TUIfly_Nordic_Logo.svg) | 2015-07-08T14:26:54Z | `6df7ed1783cd94393264f68993196c760035933a` | `{{PD-textlogo}}` `{{Trademarked}}` | wordmark removed |
| Boliviana de Aviación | BOV / OB | [Logotipo de BoA.svg](https://commons.wikimedia.org/wiki/File:Logotipo_de_BoA.svg) | 2015-03-03T07:07:58Z | `91e2b44b6ce69205395791b9a1021f940794fa89` | `{{PD-textlogo}}` `{{Trademarked}}` | wordmark removed |
| Corendon Airlines | CAI / XC | [Corendon Airlines Logo 2017.svg](https://commons.wikimedia.org/wiki/File:Corendon_Airlines_Logo_2017.svg) | 2017-07-31T15:32:28Z | `fac7f26e1609264a5500b916e7e18fc9466bac8e` | `{{PD-Textlogo}}` `{{Trademark}}` | wordmark removed |
| Condor | CFG / DE | [Condor logo 2022.svg](https://commons.wikimedia.org/wiki/File:Condor_logo_2022.svg) | 2022-04-06T12:49:32Z | `94f2c1c40b08667b5075e41e4ef8cc7ab2055f8f` | `{{PD-textlogo}}` `{{Trademarked}}` | wordmark removed |
| Lufthansa CityLine | CLH / CL | [Lufthansa Logo 2018 crane.svg](https://commons.wikimedia.org/wiki/File:Lufthansa_Logo_2018_crane.svg) | 2023-10-18T20:14:24Z | `8934e44eb3648ba8dadb07992879f9241e6fea6f` | `{{PD-textlogo}}` `{{Trademark}}` | — (same file as `svg/DLH.svg`) |
| Corendon Dutch Airlines | CND / CD | [Corendon Airlines Logo 2017.svg](https://commons.wikimedia.org/wiki/File:Corendon_Airlines_Logo_2017.svg) | 2017-07-31T15:32:28Z | `fac7f26e1609264a5500b916e7e18fc9466bac8e` | `{{PD-Textlogo}}` `{{Trademark}}` | wordmark removed (same file as `svg/CAI.svg`) |
| Cathay Pacific | CPA / CX | [Cathay Pacific Ltd. logo.svg](https://commons.wikimedia.org/wiki/File:Cathay_Pacific_Ltd._logo.svg) | 2021-04-15T01:08:52Z | `15d75c8b8cfcd90fddc00466794c923891773a8f` | `{{PD-textlogo}}` `{{Trademarked}}` | wordmark removed |
| Croatia Airlines | CTN / OU | [Croatia Airlines 2024 logo.svg](https://commons.wikimedia.org/wiki/File:Croatia_Airlines_2024_logo.svg) | 2025-11-09T21:06:01Z | `a76b2fe348473cfc533886c04e9beed5e4dc5be1` | `{{PD-shape}}` `{{Trademark}}` | wordmark removed |
| Cubana de Aviación | CUB / CU | [Cubana Airlines logo.svg](https://commons.wikimedia.org/wiki/File:Cubana_Airlines_logo.svg) | 2011-10-06T05:39:06Z | `ab14bd385c906522f4a20c2bebe02e1ee7f7be47` | `{{PD-textlogo}}` `{{Trademarked}}` | wordmark and slogan removed |
| Corendon Airlines Europe | CXI / XR | [Corendon Airlines Logo 2017.svg](https://commons.wikimedia.org/wiki/File:Corendon_Airlines_Logo_2017.svg) | 2017-07-31T15:32:28Z | `fac7f26e1609264a5500b916e7e18fc9466bac8e` | `{{PD-Textlogo}}` `{{Trademark}}` | wordmark removed (same file as `svg/CAI.svg`) |
| Air Algerie | DAH / AH | [Air Algérie Logo.svg](https://commons.wikimedia.org/wiki/File:Air_Alg%C3%A9rie_Logo.svg) | 2016-05-01T01:02:27Z | `db8e19d7bac3cdcbe4b3b3da0eb8ebcec2dcb781` | `{{PD-textlogo}}` `{{Trademark}}` | wordmark removed |
| Delta Air Lines | DAL / DL | [Delta logo.svg](https://commons.wikimedia.org/wiki/File:Delta_logo.svg) | 2018-12-18T21:10:06Z | `0da240dcc0ff4e7bd33a1baef78d024b56448236` | `{{PD-textlogo}}` `{{trademark}}` `{{TOO-US}}` | wordmark removed |
| Air Dolomiti | DLA / EN | [Air Dolomiti logo.svg](https://commons.wikimedia.org/wiki/File:Air_Dolomiti_logo.svg) | 2026-01-18T09:36:55Z | `e6a4479f739d7a1acc116e1d37eacd69c69f078f` | `{{Trademarked}}` `{{PD-textlogo}}` | wordmark removed |
| Lufthansa | DLH / LH | [Lufthansa Logo 2018 crane.svg](https://commons.wikimedia.org/wiki/File:Lufthansa_Logo_2018_crane.svg) | 2023-10-18T20:14:24Z | `8934e44eb3648ba8dadb07992879f9241e6fea6f` | `{{PD-textlogo}}` `{{Trademark}}` | — |
| Aer Lingus | EIN / EI | [Aer Lingus-Logo.svg](https://commons.wikimedia.org/wiki/File:Aer_Lingus-Logo.svg) | 2022-08-05T19:58:40Z | `591fab741ffd55afce8d90ff2337b65ea4cb9287` | `{{PD-textlogo}}` `{{Trademark}}` | wordmark and background removed |
| Ethiopian Airlines | ETH / ET | [Ethiopian Airlines Logo.svg](https://commons.wikimedia.org/wiki/File:Ethiopian_Airlines_Logo.svg) | 2021-10-07T22:37:57Z | `b2dbd7e1b2a69c4c54678b7d8ff771e965783cf0` | `{{PD-textlogo}}` `{{Trademarked}}` | wordmark removed |
| Eva Air | EVA / BR | [Logo EVA Air 02.svg](https://commons.wikimedia.org/wiki/File:Logo_EVA_Air_02.svg) | 2025-09-02T14:24:49Z | `3b9e9c5b02d59ce866686ac333167b2251eed9c8` | `{{PD-textlogo}}` `{{Trademarked}}` | wordmark removed |
| Eurowings | EWG / EW | [Eurowings Logo 2026.svg](https://commons.wikimedia.org/wiki/File:Eurowings_Logo_2026.svg) | 2026-05-18T15:24:33Z | `6f42c37428bd03ef54c996bc8c52f5075a5a13e2` | `{{pd-textlogo}}` `{{trademark}}` | wordmark removed |
| French Bee | FBU / BF | [French Bee Logo.svg](https://commons.wikimedia.org/wiki/File:French_Bee_Logo.svg) | 2022-07-22T10:27:28Z | `e4f96aa819931a6d5ea9f9847c1472aed116d72c` | `{{PD-shape}}` `{{Trademark}}` | wordmark removed |
| Firefly | FFM / FY | [Firefly Logo.svg](https://commons.wikimedia.org/wiki/File:Firefly_Logo.svg) | 2011-08-19T17:34:46Z | `10da1138ec88e2dd3c5c3e3e49b7f1778ad54de3` | `{{PD-textlogo}}` `{{Trademarked}}` | wordmark removed |
| Air Caraibes | FWI / TX | [Air Caraibes 2019 logo.svg](https://commons.wikimedia.org/wiki/File:Air_Caraibes_2019_logo.svg) | 2019-12-22T17:31:57Z | `3199dd342d733dfe472bc65e65f7a44df7cd4486` | `{{PD-textlogo}}` `{{Trademarked}}` | wordmark removed; gradient → solid |
| Air Greenland | GRL / GL | [Air Greenland Logo.svg](https://commons.wikimedia.org/wiki/File:Air_Greenland_Logo.svg) | 2016-05-01T01:08:08Z | `2df686c6af47d5efed5b19ba015c4fd1d39d5752` | `{{PD-textlogo}}` `{{Trademark}}` | wordmark removed |
| Iberia | IBE / IB | [Logotipo de Iberia.svg](https://commons.wikimedia.org/wiki/File:Logotipo_de_Iberia.svg) | 2017-03-17T20:38:17Z | `f13cc475d93fc3924eb5ff4b62de81cc313da15e` | `{{PD-textlogo}}` `{{Trademarked}}` | wordmark removed; gradient → solid |
| Israir Airlines | ISR / 6H | [Israir Airlines Logo.svg](https://commons.wikimedia.org/wiki/File:Israir_Airlines_Logo.svg) | 2024-04-06T19:55:29Z | `92cd6157b87ca054dc9823fd2cb0644d796776bc` | `{{PD-logo}}` | wordmark removed |
| Jetstar Japan | JJP / GK | [Jetstar logo.svg](https://commons.wikimedia.org/wiki/File:Jetstar_logo.svg) | 2014-05-22T08:09:54Z | `e53906765c1ca1d7c98d3cd6512b6c1f9310c956` | `{{PD-textlogo}}` `{{trademark}}` | wordmark removed (same file as `svg/JST.svg`) |
| Jetstar | JST / JQ | [Jetstar logo.svg](https://commons.wikimedia.org/wiki/File:Jetstar_logo.svg) | 2014-05-22T08:09:54Z | `e53906765c1ca1d7c98d3cd6512b6c1f9310c956` | `{{PD-textlogo}}` `{{trademark}}` | wordmark removed |
| Korean Air | KAL / KE | [Korean Air 2025 (Taegeuk).svg](https://commons.wikimedia.org/wiki/File:Korean_Air_2025_(Taegeuk).svg) | 2025-03-31T20:45:17Z | `a4a5e75ddebc0c539e2403c8a802fe75404a499b` | `{{TOO-South Korea}}` `{{PD-textlogo}}` `{{Trademarked}}` | unchanged; `airlines.json` lists it by IATA code only, ICAO code from Wikipedia |
| KLM Cityhopper | KLC / WA | [KLM logo.svg](https://commons.wikimedia.org/wiki/File:KLM_logo.svg) | 2022-07-18T09:29:50Z | `72f74ee7f90816422beab1ddfa5338f9ebcf84e2` | `{{PD-textlogo}}` `{{Trademarked}}` | wordmark removed (same file as `svg/KLM.svg`) |
| KLM | KLM / KL | [KLM logo.svg](https://commons.wikimedia.org/wiki/File:KLM_logo.svg) | 2022-07-18T09:29:50Z | `72f74ee7f90816422beab1ddfa5338f9ebcf84e2` | `{{PD-textlogo}}` `{{Trademarked}}` | wordmark removed |
| Kenya Airways | KQA / KQ | [Kenya Airways Logo.svg](https://commons.wikimedia.org/wiki/File:Kenya_Airways_Logo.svg) | 2011-11-11T11:13:53Z | `5921c6e790ded8c87ba59d081a2c0e01fd6ce554` | `{{Trademarked}}` `{{PD-textlogo}}` | wordmark and tagline removed |
| LATAM Chile | LAN / LA | [Latam-logo -v (Indigo).svg](https://commons.wikimedia.org/wiki/File:Latam-logo_-v_(Indigo).svg) | 2015-09-23T16:01:29Z | `2d63b9c5ed294e9f9a451e57f47ab93c9d293f24` | `{{PD-textlogo}}` `{{Trademarked}}` | wordmark removed |
| LATAM Paraguay | LAP / PZ | [Latam-logo -v (Indigo).svg](https://commons.wikimedia.org/wiki/File:Latam-logo_-v_(Indigo).svg) | 2015-09-23T16:01:29Z | `2d63b9c5ed294e9f9a451e57f47ab93c9d293f24` | `{{PD-textlogo}}` `{{Trademarked}}` | wordmark removed (same file as `svg/LAN.svg`) |
| Nouvelair | LBT / BJ | [Nouvelair Logo.svg](https://commons.wikimedia.org/wiki/File:Nouvelair_Logo.svg) | 2016-06-29T13:09:52Z | `02b74d3d1f89e9822c079370208b25918e4b7783` | `{{PD-textlogo}}` `{{Trademarked}}` | wordmark removed |
| Luxair | LGL / LG | [Luxair Logo.svg](https://commons.wikimedia.org/wiki/File:Luxair_Logo.svg) | 2015-01-07T03:08:56Z | `ce335645e1265c41552e8f6e28575f242c5be8ce` | `{{PD-textlogo}}` `{{Trademark}}` | wordmark removed |
| Lufthansa City | LHX / VL | [Lufthansa Logo 2018 crane.svg](https://commons.wikimedia.org/wiki/File:Lufthansa_Logo_2018_crane.svg) | 2023-10-18T20:14:24Z | `8934e44eb3648ba8dadb07992879f9241e6fea6f` | `{{PD-textlogo}}` `{{Trademark}}` | — (same file as `svg/DLH.svg`) |
| LATAM Ecuador | LNE / XL | [Latam-logo -v (Indigo).svg](https://commons.wikimedia.org/wiki/File:Latam-logo_-v_(Indigo).svg) | 2015-09-23T16:01:29Z | `2d63b9c5ed294e9f9a451e57f47ab93c9d293f24` | `{{PD-textlogo}}` `{{Trademarked}}` | wordmark removed (same file as `svg/LAN.svg`) |
| EgyptAir | MSR / MS | [Egyptair-Logo-2010.svg](https://commons.wikimedia.org/wiki/File:Egyptair-Logo-2010.svg) | 2015-05-24T17:53:01Z | `e022f9c8e625fa56775542c91c1ad9597b6119d9` | `{{PD-textlogo}}` `{{Trademark}}` | wordmark removed |
| Philippine Airlines | PAL / PR | [Philippine Airlines logo.svg](https://commons.wikimedia.org/wiki/File:Philippine_Airlines_logo.svg) | 2025-11-21T03:46:38Z | `5a8606c98ff95cf541339cbc6d9b22d575399a2a` | `{{PD-shape}}` `{{Trademark}}` | wordmark removed |
| Royal Air Maroc | RAM / AT | [Logo Royal Air Maroc.svg](https://commons.wikimedia.org/wiki/File:Logo_Royal_Air_Maroc.svg) | 2020-10-07T14:34:30Z | `d5d4c5de9faca34aa6082bddf5dbb48ed90ffd83` | `{{PD-textlogo}}` `{{Trademark}}` | wordmark removed |
| Riyadh Air | RXI / RX | [Riyadh Air Logo.svg](https://commons.wikimedia.org/wiki/File:Riyadh_Air_Logo.svg) | 2026-11-03T03:41:12Z | `57a0c026c56ad3c75c2daaf1a72e0606a0d34d7c` | `{{PD-textlogo}}` `{{Trademarked}}` | wordmark removed |
| South African Airways | SAA / SA | [South African Airways 2019 logo.svg](https://commons.wikimedia.org/wiki/File:South_African_Airways_2019_logo.svg) | 2025-11-21T04:17:25Z | `b2cb9201bdb2026b41d014eae56f208556df5ca5` | `{{PD-shape}}` `{{Trademark}}` | wordmark removed |
| S7 Airlines | SBI / S7 | [S7 new logo.svg](https://commons.wikimedia.org/wiki/File:S7_new_logo.svg) | 2016-02-24T07:59:17Z | `bdce398af258d04e60c1b2447959b664f798855c` | `{{PD-textlogo}}` `{{Trademarked}}` | wordmark removed; `airlines.json` lists it by IATA code only, ICAO code from Wikipedia |
| Solaseed Air | SNJ / 6J | [Solaseed Air logo.svg](https://commons.wikimedia.org/wiki/File:Solaseed_Air_logo.svg) | 2015-05-25T04:19:31Z | `444cce8eb9e9c3c1c47503cde0c1dd6ad44e2218` | `{{PD-textlogo}}` `{{Trademark}}` | wordmark removed |
| Southwest Airlines | SWA / WN | [Southwest Airlines logo 2014.svg](https://commons.wikimedia.org/wiki/File:Southwest_Airlines_logo_2014.svg) | 2026-06-01T09:22:34Z | `72970fa272aef1add7381e4431f5b255acff251e` | `{{PD-textlogo}}` `{{trademarked}}` | wordmark removed; gradient → solid |
| Swiss International Air Lines | SWR / LX | [Swiss International Air Lines Logo 2011.svg](https://commons.wikimedia.org/wiki/File:Swiss_International_Air_Lines_Logo_2011.svg) | 2011-10-23T03:05:16Z | `154b503e4e8ac0fae0aa1103fcb8cdc4233fe364` | `{{PD-textlogo}}` `{{Trademark}}` | wordmark removed |
| Sun Express | SXS / XQ | [SunExpress Logo.svg](https://commons.wikimedia.org/wiki/File:SunExpress_Logo.svg) | 2015-05-25T11:35:26Z | `5cb53c9599669fe9571edb4583ea87fc89bdb151` | `{{PD-textlogo}}` `{{Trademark}}` | wordmark removed |
| LATAM Brasil | TAM / JJ | [Latam-logo -v (Indigo).svg](https://commons.wikimedia.org/wiki/File:Latam-logo_-v_(Indigo).svg) | 2015-09-23T16:01:29Z | `2d63b9c5ed294e9f9a451e57f47ab93c9d293f24` | `{{PD-textlogo}}` `{{Trademarked}}` | wordmark removed (same file as `svg/LAN.svg`) |
| TUI Airlines Netherlands | TFL / OR | [TUIfly Nordic Logo.svg](https://commons.wikimedia.org/wiki/File:TUIfly_Nordic_Logo.svg) | 2015-07-08T14:26:54Z | `6df7ed1783cd94393264f68993196c760035933a` | `{{PD-textlogo}}` `{{Trademarked}}` | wordmark removed (same file as `svg/BLX.svg`) |
| Thai Airways | THA / TG | [Thai Airways logo.svg](https://commons.wikimedia.org/wiki/File:Thai_Airways_logo.svg) | 2023-03-29T15:34:58Z | `a1adb62bec9f483026c7fb9661feb564386a6c09` | `{{PD-textlogo}}` `{{Trademark}}` | wordmark removed |
| Turkish Airlines | THY / TK | [Turkish Airlines logo 2019 compact.svg](https://commons.wikimedia.org/wiki/File:Turkish_Airlines_logo_2019_compact.svg) | 2020-11-24T10:26:05Z | `5d542504a0d353979cb4c1c30f892a8c91bc9835` | `{{PD-textlogo}}` `{{Trademark}}` | wordmark removed |
| Air Transat | TSC / TS | [Air Transat logo.svg](https://commons.wikimedia.org/wiki/File:Air_Transat_logo.svg) | 2026-08-19T17:38:00Z | `1b4a2135a25b733dbfad6e67610fc73b766eaadd` | `{{PD-textlogo}}` `{{Trademark}}` | wordmark removed |
| Volaris | VOI / Y4 | [Volaris logo.svg](https://commons.wikimedia.org/wiki/File:Volaris_logo.svg) | 2016-01-08T03:05:42Z | `9f5eb21784420fab3aaa0096b2d4ee1deb3b6522` | `{{PD-textlogo}}` `{{Trademark}}` | wordmark and white background removed |
| SCAT | VSV / DV | [SCAT Air Company Logo.svg](https://commons.wikimedia.org/wiki/File:SCAT_Air_Company_Logo.svg) | 2016-12-08T15:35:55Z | `e8d34e8068b52ec30900e664b4a3ef9ee4cee005` | `{{PD-textlogo}}` `{{Trademark}}` | wordmark removed |
| Avelo Airlines | VXP / XP | [Avelo Airlines Logo.svg](https://commons.wikimedia.org/wiki/File:Avelo_Airlines_Logo.svg) | 2021-04-29T17:07:45Z | `ed815adf741d09534a24b3edb5eeaac91712ec40` | `{{PD-shape}}` `{{Trademark}}` | wordmark removed |

## Notable airlines without an icon

These airlines get the app's generic icon (state of Wikimedia Commons in December 2026):

- **No public-domain file with the symbol** (Commons has nothing, only historic logos, or only a
  wordmark file): United Airlines, Air China, China Eastern, China Southern, Hainan, Sichuan,
  Shenzhen, Shandong, Spring Airlines, Garuda Indonesia, Malaysia Airlines, Singapore Airlines,
  Qatar Airways, Saudia, Oman Air, Royal Jordanian, Middle East Airlines, SriLankan, Air Astana,
  Uzbekistan Airways, RwandAir, Tunisair, Air Mauritius, Fiji Airways, Air Tahiti Nui, Air Niugini,
  Copa Airlines, Aeroméxico, Aerolíneas Argentinas, Vietnam Airlines, China Airlines, Japan
  Airlines, Qantas, Hawaiian Airlines, Kuwait Airways, Ryanair (the free file has no harp),
  British Airways (no Speedmarque), LOT (no crane).
- **Logo is lettering only**: Emirates and Etihad (Arabic and Latin lettering), Pakistan
  International (Urdu and Latin lettering), easyJet, Wizz Air, Vueling, Transavia, Norwegian, SAS,
  Finnair, TAP Air Portugal, Alaska Airlines, ANA, IndiGo, Air India Express, AirAsia, AirAsia X,
  Scoot, VietJet, Cebu Pacific, JetBlue, Frontier, WestJet, Horizon Air, SkyWest, Republic Airways,
  Envoy, Avianca, Air Serbia, airBaltic, Icelandair, Pegasus, AJet, Smartwings, Utair, Ural
  Airlines, Air Arabia, flyadeal, Jazeera Airways, Gulf Air, Air Cairo, Discover Airlines, Air
  Nostrum, Air Corsica, Air Montenegro, airblue, Aurigny, Bahamasair, Cabo Verde Airlines,
  Conviasa, Iberia Express, Tigerair Taiwan, Binter, Air Do, Eastar Jet, Air Seoul, Fastjet,
  JetSMART, Sky Airline, Jazz, Canadian North, Arkia, Enter Air, Air Austral (letter emblem),
  Virgin Atlantic (the flag carries the Virgin signature).
- **Symbol too thin or too small to read at icon size**: Widerøe, Endeavor Air, Air Busan,
  Belavia, Breeze Airways, Viva Aerobus, Silver Airways.
- **Licence not certain enough**: Aeroflot (public domain in Russia only because the copyright
  expired, `{{PD-Russia-2008}}`, with a `{{Communist symbol}}` notice); Air Macau (the page carries
  an undefined `{{NoTOO-Macau}}` tag); Air Tanzania (author unknown, emblem drawn with clipping);
  Xiamen Airlines, TAROM, Volotea, Smartavia, Portugália, Aeroitalia, El Al's emblem file and the
  crown-only KLM file (CC BY-SA, not public domain); `British Airways.svg` (open deletion request).
- **Listed in the app only by IATA code** (Korean Air, S7 and Azul above are included this way):
  HK Express (the Commons file is the "HK express" wordmark, and its page carries the same
  undefined `{{NoTOO-Hong_Kong}}` tag as Air Macau's), T'way Air and flynas (lettering only),
  Porter Airlines (the free file is the "porter" wordmark, without the raccoon), Juneyao Airlines
  (no logo file on Commons); Flybondi and Iran Air were not checked.
- **Not operating**: Spirit Airlines (ended in the app's list), Virgin Australia (no current entry
  in the app's list), Czech Airlines (own flights ended 2024), Jetstar Asia (closed 2025),
  Vistara (merged into Air India).
- **Not reviewed** (Commons' download rate limit ran out; candidate files exist): SkyAlps,
  Freebird Airlines, Wamos Air, Nordwind Airlines, StarFlyer.
