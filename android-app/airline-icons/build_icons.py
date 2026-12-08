#!/usr/bin/env python3
"""Build app/src/main/assets/airline-icons.json from the SVG files in svg/.

Standard library only. Re-running it regenerates the asset byte for byte:

    python3 -I android-app/airline-icons/build_icons.py

Every SVG in svg/ is the unmodified file from Wikimedia Commons (see SOURCES.md);
its SHA-1 is checked against CONFIG below. The script flattens each file into
plain paths: transforms, viewBox offsets and shapes are baked into absolute
"M L C Q Z" path data, colours are resolved to #RRGGBB / #AARRGGBB, text and
other parts named in CONFIG (wordmarks, backgrounds) are dropped, and the result
is scaled into a viewport that starts at 0,0 with a small even margin.

Debug helpers (not needed for the build):
    --list ICAO     print every drawable element of that icon with its index,
                    ids, colours and bounding box (in the SVG's own units)
    --svg-dir DIR   also write each converted icon as a small SVG to DIR
"""
import hashlib
import json
import math
import os
import re
import sys
import xml.etree.ElementTree as ET

HERE = os.path.dirname(os.path.abspath(__file__))
SVG_DIR = os.path.join(HERE, 'svg')
OUT = os.path.join(HERE, '..', 'app', 'src', 'main', 'assets', 'airline-icons.json')
AIRLINES = os.path.join(HERE, '..', 'app', 'src', 'main', 'assets', 'airlines.json')

SIZE = 100.0     # the longer side of every viewport
MARGIN = 2.0     # even margin on all four sides, in viewport units

# One entry per icon, sorted by ICAO in the output.
#   src      SVG file in svg/ (default "<icao>.svg"); several airlines may share one
#   sha1     SHA-1 of that file as listed by Commons (checked on every run)
#   drop     drawable elements to leave out: "#id" (element or any ancestor with
#            that id), "n" or "n-m" (indices as printed by --list)
#   keep     like drop, but keeps only the listed elements
#   region   [x0, y0, x1, y1] in the SVG's own units: keep only elements whose
#            bounding-box centre lies inside (used to separate symbol and wordmark)
#   split    with region: test each subpath instead of each element (for files that
#            draw the symbol and the wordmark as one path)
#   colors   {"#RRGGBB": "#RRGGBB"} replacement for gradient fills that average badly
#   lettering  True for a wordmark (the airline's name written out), used only where Commons
#            has no public-domain symbol; written to the asset as "lettering": true
#   dark     how the app draws the icon on a dark card, set only where the app's own rule
#            (ink for a one-colour icon below 2:1 contrast, a disc when any colour of a
#            multi-colour icon is below 1.5:1) looks wrong: "plain" (as is), "disc" (on a
#            light disc or pill) or "ink" (one colour, in the text colour)
#   ended    the validTo date of an airline that no longer flies, as in airlines.json; its
#            codes are those of that dated entry and must not belong to a current airline,
#            unless the icon is dated
#   dated    with ended: the icon serves its codes only from the validFrom to the validTo of
#            that dated entry (written to the asset as "from" and "to"), for an airline whose
#            codes another airline uses now or used before; the app then picks the icon by the
#            flight's date
#   iataOnly note for an airline that airlines.json lists only under its IATA code (no ICAO):
#            icao is then the airline's real ICAO code, and the check against airlines.json
#            matches IATA code and name instead (the app finds these icons by IATA code)
CONFIG = [
    {'icao': 'AAL', 'iata': 'AA', 'name': 'American Airlines', 'sha1': 'afde8b22ed4509ff8cbb15f741cab161ae58e890'},
    {'icao': 'AAR', 'iata': 'OZ', 'name': 'Asiana Airlines', 'sha1': 'a7c9fb9475ff954c5702e231a23f69d5167ee2d9', 'keep': ['0']},
    {'icao': 'AAY', 'iata': 'G4', 'name': 'Allegiant Air', 'sha1': '5d45811ae3374de86d82b89c058d2baaf9d6db55', 'keep': ['0', '1']},
    {'icao': 'ABY', 'iata': 'G9', 'name': 'Air Arabia', 'sha1': '8e448d3b676eebe4a5a4df6bad2f71c2c6fdbced', 'lettering': True},
    {'icao': 'ACA', 'iata': 'AC', 'name': 'Air Canada', 'sha1': '3fb26cb16d1d892b348ff6c4c8b3f6ebac78df89', 'keep': ['0']},
    {'icao': 'ADR', 'iata': 'JP', 'name': 'Adria Airways', 'sha1': 'f0568e9f76fe1b25864d1e45e7ea937ba6c3c136', 'lettering': True, 'ended': '2019-10-01'},
    {'icao': 'AEA', 'iata': 'UX', 'name': 'Air Europa', 'sha1': 'dbf2985c83f945ad5678572f93f619e47a8fedc1', 'keep': ['1']},
    {'icao': 'AEE', 'iata': 'A3', 'name': 'Aegean Airlines', 'sha1': 'ac495e8db9377df21e502dffeb93da4fb638e431', 'keep': ['0-3']},
    {'icao': 'AFG', 'iata': 'FG', 'name': 'Ariana Afghan Airlines', 'sha1': '6a77b36d5c70ba828d41b821a4a128c175577b21', 'keep': ['1']},
    {'icao': 'AFR', 'iata': 'AF', 'name': 'Air France', 'sha1': '2ad009cb38cd7e5a5512d29091097a00348a9884', 'keep': ['0']},
    {'icao': 'AHY', 'iata': 'J2', 'name': 'Azerbaijan Airlines', 'sha1': 'ab3422ccf3c62216e29adf8dd98db1a4ca403307', 'keep': ['0-7']},
    {'icao': 'AIC', 'iata': 'AI', 'name': 'Air India', 'sha1': '23a9c932765f1a5c1425b2fc70bce39ba9986625', 'keep': ['8', '9']},
    {'icao': 'AIJ', 'iata': '4O', 'name': 'Interjet', 'sha1': 'babd294749b0d6e7b22c8766d3df9c81a87384bc', 'keep': ['8', '9'], 'ended': '2020-12-02'},
    {'icao': 'AIQ', 'iata': 'FD', 'name': 'Thai AirAsia', 'src': 'AXM.svg', 'sha1': '0bd5b0d1269ba0f21854a4c6793a96c577e17af9'},
    {'icao': 'AKJ', 'iata': 'QP', 'name': 'Akasa Air', 'sha1': '26bb49fa92bdd21a01f03f2a47f0e4a2e82414a2', 'keep': ['1', '2']},
    {'icao': 'AKX', 'iata': 'EH', 'name': 'ANA Wings', 'src': 'ANA.svg', 'sha1': '6011735b5e40b53b120fb33c43754f4b289a972c', 'lettering': True},
    {'icao': 'ANA', 'iata': 'NH', 'name': 'All Nippon Airways', 'sha1': '6011735b5e40b53b120fb33c43754f4b289a972c', 'lettering': True},
    {'icao': 'ANZ', 'iata': 'NZ', 'name': 'Air New Zealand', 'sha1': 'b626d14681ccd8bd1b23d5a1931dae7b1a485b4b', 'keep': ['#koru']},
    {'icao': 'ARA', 'iata': 'W3', 'name': 'Arik Air', 'sha1': 'c3e9a1fb60ed3435cfb88045118dddf9ca210950', 'keep': ['0', '5']},
    {'icao': 'ARE', 'iata': '4C', 'name': 'LAN COLOMBIA AIRLINES', 'src': 'LAN.svg', 'sha1': '2d63b9c5ed294e9f9a451e57f47ab93c9d293f24', 'keep': ['5-11']},
    {'icao': 'ARG', 'iata': 'AR', 'name': 'Aerolineas Argentinas', 'sha1': 'ae180226d05044da264f90c1179053ad31214233', 'lettering': True},
    {'icao': 'ASA', 'iata': 'AS', 'name': 'Alaska Airlines', 'sha1': '2580384434ec55ae761a86ee62afee9e38667da3', 'lettering': True},
    {'icao': 'ASL', 'iata': 'JU', 'name': 'Air Serbia', 'sha1': '66a10a649d8f0367681da97d294c498455f6846e', 'lettering': True},
    {'icao': 'AUA', 'iata': 'OS', 'name': 'Austrian Airlines', 'sha1': '4ac8cdee34a3db9794abc101bdacf3b994e4958f', 'region': [188, 0, 251, 37], 'split': True},
    {'icao': 'AVA', 'iata': 'AV', 'name': 'Avianca', 'sha1': '55ce04428ea56660839ff6f8d5d6a666104765e8', 'lettering': True},
    {'icao': 'AWE', 'iata': 'US', 'name': 'US Airways', 'sha1': 'ae7e7c5645feaea34dae8640db08f8886096c2f1', 'keep': ['10-15'], 'ended': '2015-10-17'},
    {'icao': 'AWQ', 'iata': 'QZ', 'name': 'Indonesia AirAsia', 'src': 'AXM.svg', 'sha1': '0bd5b0d1269ba0f21854a4c6793a96c577e17af9'},
    {'icao': 'AXB', 'iata': 'IX', 'name': 'Air India Express', 'sha1': 'd8a5ece1db308369c6dcbaa9a877065eb61b1b35', 'lettering': True},
    {'icao': 'AXM', 'iata': 'AK', 'name': 'AirAsia', 'sha1': '0bd5b0d1269ba0f21854a4c6793a96c577e17af9'},
    {'icao': 'AZA', 'iata': 'AZ', 'name': 'Alitalia', 'sha1': 'a2d79e44a2349052d680c175faff16280f1fbdab', 'lettering': True, 'ended': '2021-10-15'},
    {'icao': 'AZU', 'iata': 'AD', 'name': 'Azul Brazilian Airlines', 'sha1': '0a295349dfc1d2ee3d7f55e8f684609adee8de52', 'keep': ['1-31'], 'iataOnly': 'airlines.json lists Azul only under IATA AD (no ICAO code); AZU is its ICAO code per Wikipedia/Wikidata'},
    {'icao': 'BAV', 'iata': 'QH', 'name': 'Bamboo Airways', 'sha1': '59c76e1d4fd192b53c0741e1688c9d22b2e16a80', 'keep': ['0-6']},
    {'icao': 'BAW', 'iata': 'BA', 'name': 'British Airways', 'sha1': '0619a60ca9e753d75f6f8c4ad59d7b63e3de9905', 'lettering': True},
    {'icao': 'BBA', 'iata': 'BG', 'name': 'Biman Bangladesh Airlines', 'sha1': '60fc5708c18151d06ceb5c55084718df70a3d757', 'keep': ['0', '1']},
    {'icao': 'BEE', 'iata': 'BE', 'name': 'Flybe', 'sha1': '16f8e570af152619eac0aceccad572b4da479afe', 'lettering': True, 'ended': '2023-01-29'},
    {'icao': 'BEL', 'iata': 'SN', 'name': 'Brussels Airlines', 'sha1': '014e6a001c0855ecdb2923178716afdcbedbc588', 'keep': ['2-10']},
    {'icao': 'BER', 'iata': 'AB', 'name': 'Air Berlin', 'sha1': 'faad07f18478a7889505363ae05e20532773ccce', 'keep': ['0-3'], 'ended': '2017-10-28', 'dated': True},
    {'icao': 'BKP', 'iata': 'PG', 'name': 'Bangkok Airways', 'sha1': '7f2fe03191b08edbb346c261b17446db816a7e81', 'keep': ['1-3']},
    {'icao': 'BLX', 'iata': '6B', 'name': 'TUIfly Nordic', 'sha1': '6df7ed1783cd94393264f68993196c760035933a', 'keep': ['9', '10']},
    {'icao': 'BMA', 'iata': 'BD', 'name': 'British Midland Airways Limited', 'sha1': '37f0869c51a007170e459f45bab9dfeada080802', 'lettering': True, 'ended': '2012-10-28'},
    {'icao': 'BOV', 'iata': 'OB', 'name': 'Boliviana de Aviación', 'sha1': '91e2b44b6ce69205395791b9a1021f940794fa89', 'keep': ['27-32']},
    {'icao': 'BTI', 'iata': 'BT', 'name': 'airBaltic', 'sha1': '523dd185d9c19aa5adc04da6a1edc6f5252c7fe2', 'lettering': True, 'dark': 'plain'},
    {'icao': 'CAI', 'iata': 'XC', 'name': 'Corendon Airlines', 'sha1': 'fac7f26e1609264a5500b916e7e18fc9466bac8e', 'keep': ['0', '1']},
    {'icao': 'CAL', 'iata': 'CI', 'name': 'China Airlines', 'sha1': 'cbf2f6062d935e6fabb0b53bbf941df01db637ca', 'lettering': True},
    {'icao': 'CFE', 'iata': 'CJ', 'name': 'BA Cityflyer', 'src': 'BAW.svg', 'sha1': '0619a60ca9e753d75f6f8c4ad59d7b63e3de9905', 'lettering': True},
    {'icao': 'CFG', 'iata': 'DE', 'name': 'Condor', 'sha1': '94f2c1c40b08667b5075e41e4ef8cc7ab2055f8f', 'keep': ['1']},
    {'icao': 'CLH', 'iata': 'CL', 'name': 'Lufthansa CityLine', 'src': 'DLH.svg', 'sha1': '8934e44eb3648ba8dadb07992879f9241e6fea6f'},
    {'icao': 'CND', 'iata': 'CD', 'name': 'Corendon Dutch Airlines', 'src': 'CAI.svg', 'sha1': 'fac7f26e1609264a5500b916e7e18fc9466bac8e', 'keep': ['0', '1']},
    {'icao': 'COA', 'iata': 'CO', 'name': 'Continental Airlines', 'sha1': '967eef28d0f5ec81a2e958207c5bb9f185fb7847', 'lettering': True, 'ended': '2013-01-01'},
    {'icao': 'CPA', 'iata': 'CX', 'name': 'Cathay Pacific', 'sha1': '15d75c8b8cfcd90fddc00466794c923891773a8f', 'region': [0, 0, 3.5, 3.71], 'split': True},
    {'icao': 'CSN', 'iata': 'CZ', 'name': 'China Southern Airlines', 'sha1': 'fbbe9fe8c9013a098e5afab793825163322f8c11', 'lettering': True},
    {'icao': 'CTN', 'iata': 'OU', 'name': 'Croatia Airlines', 'sha1': 'a76b2fe348473cfc533886c04e9beed5e4dc5be1', 'keep': ['15-20']},
    {'icao': 'CUB', 'iata': 'CU', 'name': 'Cubana de Aviación', 'sha1': 'ab14bd385c906522f4a20c2bebe02e1ee7f7be47', 'keep': ['20-23']},
    {'icao': 'CXI', 'iata': 'XR', 'name': 'Corendon Airlines Europe', 'src': 'CAI.svg', 'sha1': 'fac7f26e1609264a5500b916e7e18fc9466bac8e', 'keep': ['0', '1']},
    {'icao': 'DAH', 'iata': 'AH', 'name': 'Air Algerie', 'sha1': 'db8e19d7bac3cdcbe4b3b3da0eb8ebcec2dcb781', 'region': [0, 0, 176, 80], 'split': True},
    {'icao': 'DAL', 'iata': 'DL', 'name': 'Delta Air Lines', 'sha1': '0da240dcc0ff4e7bd33a1baef78d024b56448236', 'keep': ['0-2']},
    {'icao': 'DLA', 'iata': 'EN', 'name': 'Air Dolomiti', 'sha1': 'e6a4479f739d7a1acc116e1d37eacd69c69f078f', 'keep': ['2']},
    {'icao': 'DLH', 'iata': 'LH', 'name': 'Lufthansa', 'sha1': '8934e44eb3648ba8dadb07992879f9241e6fea6f'},
    {'icao': 'EIN', 'iata': 'EI', 'name': 'Aer Lingus', 'sha1': '591fab741ffd55afce8d90ff2337b65ea4cb9287', 'keep': ['1']},
    {'icao': 'EJU', 'iata': 'EC', 'name': 'EasyJet Europe', 'src': 'EZY.svg', 'sha1': '81fd588fcf695542f71fc766344b6c5129944324', 'lettering': True},
    {'icao': 'ELL', 'iata': 'OV', 'name': 'Estonian Air', 'sha1': '6fb1e85831365edcf1be4ed38db2fde460fb00f6', 'keep': ['0'], 'ended': '2016-01-01'},
    {'icao': 'ETD', 'iata': 'EY', 'name': 'Etihad Airways', 'sha1': 'be7ba1f28a1f398ce525387bff722e64e204b80c', 'lettering': True},
    {'icao': 'ETH', 'iata': 'ET', 'name': 'Ethiopian Airlines', 'sha1': 'b2dbd7e1b2a69c4c54678b7d8ff771e965783cf0', 'region': [415, 0, 570, 125], 'split': True},
    {'icao': 'EVA', 'iata': 'BR', 'name': 'Eva Air', 'sha1': '3b9e9c5b02d59ce866686ac333167b2251eed9c8', 'keep': ['1-6']},
    {'icao': 'EWG', 'iata': 'EW', 'name': 'Eurowings', 'sha1': '6f42c37428bd03ef54c996bc8c52f5075a5a13e2', 'region': [115, 0, 156, 18], 'split': True},
    {'icao': 'EZS', 'iata': 'DS', 'name': 'easyJet Switzerland', 'src': 'EZY.svg', 'sha1': '81fd588fcf695542f71fc766344b6c5129944324', 'lettering': True},
    {'icao': 'EZY', 'iata': 'U2', 'name': 'EasyJet', 'sha1': '81fd588fcf695542f71fc766344b6c5129944324', 'lettering': True},
    {'icao': 'FBU', 'iata': 'BF', 'name': 'French Bee', 'sha1': 'e4f96aa819931a6d5ea9f9847c1472aed116d72c', 'keep': ['2-5']},
    {'icao': 'FFM', 'iata': 'FY', 'name': 'Firefly', 'sha1': '10da1138ec88e2dd3c5c3e3e49b7f1778ad54de3', 'keep': ['0', '9-13']},
    {'icao': 'FIN', 'iata': 'AY', 'name': 'Finnair', 'sha1': 'bea0482d67387c21ebd394383f503125d6edbebf', 'lettering': True},
    {'icao': 'FWI', 'iata': 'TX', 'name': 'Air Caraibes', 'sha1': '3199dd342d733dfe472bc65e65f7a44df7cd4486', 'keep': ['8-10', '14-24']},
    {'icao': 'GFA', 'iata': 'GF', 'name': 'Gulf Air', 'sha1': '331d93f6ca6584d8d4a01365c7b0fc3b415452f9', 'lettering': True, 'dark': 'ink'},
    {'icao': 'GIA', 'iata': 'GA', 'name': 'Garuda Indonesia', 'sha1': '201e6543ff12d6d4f1ff8ee7757de6feb98bb935', 'lettering': True},
    {'icao': 'GLG', 'iata': '2K', 'name': 'Avianca Ecuador', 'src': 'AVA.svg', 'sha1': '55ce04428ea56660839ff6f8d5d6a666104765e8', 'lettering': True},
    {'icao': 'GRL', 'iata': 'GL', 'name': 'Air Greenland', 'sha1': '2df686c6af47d5efed5b19ba015c4fd1d39d5752', 'region': [460, 0, 600, 168], 'split': True},
    {'icao': 'GWI', 'iata': '4U', 'name': 'Germanwings', 'sha1': 'a6af5af512f59d201a2d6f011858c14fd68d1c36', 'lettering': True, 'ended': '2020-03-25'},
    {'icao': 'HVN', 'iata': 'VN', 'name': 'Vietnam Airlines', 'sha1': 'fe9d6eb00e8f50b92cb63721f64d651dd6f3fa31', 'lettering': True},
    {'icao': 'IBE', 'iata': 'IB', 'name': 'Iberia', 'sha1': 'f13cc475d93fc3924eb5ff4b62de81cc313da15e', 'keep': ['1', '2']},
    {'icao': 'IGO', 'iata': '6E', 'name': 'IndiGo', 'sha1': 'fc945227200ff8569f05f2d6b3b27cfe5b05ff8b', 'lettering': True},
    {'icao': 'ISR', 'iata': '6H', 'name': 'Israir Airlines', 'sha1': '92cd6157b87ca054dc9823fd2cb0644d796776bc', 'keep': ['13']},
    {'icao': 'ISS', 'iata': 'IG', 'name': 'Air Italy', 'sha1': '4066cb365180f00d1abebe9b1b74b359b9c1c772', 'lettering': True, 'ended': '2020-02-12', 'dated': True},
    {'icao': 'JBU', 'iata': 'B6', 'name': 'JetBlue Airways', 'sha1': '94d2d8e212e475ae7509b2a7d231b2db895c57a5', 'lettering': True},
    {'icao': 'JJP', 'iata': 'GK', 'name': 'Jetstar Japan', 'src': 'JST.svg', 'sha1': 'e53906765c1ca1d7c98d3cd6512b6c1f9310c956', 'keep': ['1']},
    {'icao': 'JST', 'iata': 'JQ', 'name': 'Jetstar', 'sha1': 'e53906765c1ca1d7c98d3cd6512b6c1f9310c956', 'keep': ['1']},
    {'icao': 'JZR', 'iata': 'J9', 'name': 'Jazeera Airways', 'sha1': '56a72bfc2037eb83362806ebdc0fa805758bfda2', 'lettering': True},
    {'icao': 'KAL', 'iata': 'KE', 'name': 'Korean Air', 'sha1': 'a4a5e75ddebc0c539e2403c8a802fe75404a499b', 'iataOnly': 'airlines.json lists Korean Air only under IATA KE (no ICAO code); KAL is its ICAO code per Wikipedia/Wikidata'},
    {'icao': 'KFR', 'iata': 'IT', 'name': 'Kingfisher Airlines', 'sha1': 'd5a791214bae92b8d9ed8e3f68c952f1352fffbd', 'lettering': True, 'ended': '2013-01-01'},
    {'icao': 'KLC', 'iata': 'WA', 'name': 'KLM Cityhopper', 'src': 'KLM.svg', 'sha1': '72f74ee7f90816422beab1ddfa5338f9ebcf84e2', 'keep': ['0']},
    {'icao': 'KLM', 'iata': 'KL', 'name': 'KLM', 'sha1': '72f74ee7f90816422beab1ddfa5338f9ebcf84e2', 'keep': ['0']},
    {'icao': 'KNE', 'iata': 'XY', 'name': 'Nas Air', 'sha1': '4ff7c36103b66be30aebaf006fe77d82418cb345', 'keep': ['0-6'], 'lettering': True, 'iataOnly': "airlines.json lists flynas only as Nas Air under IATA XY (no ICAO code); KNE is its ICAO code per Wikipedia (also on the app's ended 2005-2009 Kayala Airline entry)"},
    {'icao': 'KQA', 'iata': 'KQ', 'name': 'Kenya Airways', 'sha1': '5921c6e790ded8c87ba59d081a2c0e01fd6ce554', 'keep': ['0', '1']},
    {'icao': 'LAN', 'iata': 'LA', 'name': 'LATAM Chile', 'sha1': '2d63b9c5ed294e9f9a451e57f47ab93c9d293f24', 'keep': ['5-11']},
    {'icao': 'LAP', 'iata': 'PZ', 'name': 'LATAM Paraguay', 'src': 'LAN.svg', 'sha1': '2d63b9c5ed294e9f9a451e57f47ab93c9d293f24', 'keep': ['5-11']},
    {'icao': 'LBT', 'iata': 'BJ', 'name': 'Nouvelair', 'sha1': '02b74d3d1f89e9822c079370208b25918e4b7783', 'keep': ['0', '1']},
    {'icao': 'LGL', 'iata': 'LG', 'name': 'Luxair', 'sha1': 'ce335645e1265c41552e8f6e28575f242c5be8ce', 'keep': ['0']},
    {'icao': 'LHX', 'iata': 'VL', 'name': 'Lufthansa City', 'src': 'DLH.svg', 'sha1': '8934e44eb3648ba8dadb07992879f9241e6fea6f'},
    {'icao': 'LNE', 'iata': 'XL', 'name': 'LATAM Ecuador', 'src': 'LAN.svg', 'sha1': '2d63b9c5ed294e9f9a451e57f47ab93c9d293f24', 'keep': ['5-11']},
    {'icao': 'LRC', 'iata': 'LR', 'name': 'Avianca Costa Rica', 'src': 'AVA.svg', 'sha1': '55ce04428ea56660839ff6f8d5d6a666104765e8', 'lettering': True},
    {'icao': 'MAC', 'iata': '3O', 'name': 'Air Arabia Maroc', 'src': 'ABY.svg', 'sha1': '8e448d3b676eebe4a5a4df6bad2f71c2c6fdbced', 'lettering': True},
    {'icao': 'MAH', 'iata': 'MA', 'name': 'Malév Hungarian Airlines', 'sha1': 'ff92c06fc453c26c0a03c069d75b8a04dea6c35d', 'keep': ['1'], 'colors': {'#FFFFFF': '#235099'}, 'lettering': True, 'ended': '2018-04-10'},
    {'icao': 'MSR', 'iata': 'MS', 'name': 'EgyptAir', 'sha1': 'e022f9c8e625fa56775542c91c1ad9597b6119d9', 'region': [84, 0, 100, 15], 'split': True},
    {'icao': 'NKS', 'iata': 'NK', 'name': 'Spirit Airlines', 'sha1': '199e3e264ef8550f28241ab861bae64a2dcf8750', 'drop': ['9'], 'lettering': True, 'ended': '2026-05-03'},
    {'icao': 'NOZ', 'iata': 'DY', 'name': 'Norwegian Air Shuttle', 'sha1': 'a102bb9d0d01a431db7360d72086b73790c30c90', 'lettering': True},
    {'icao': 'NWA', 'iata': 'NW', 'name': 'Northwest Airlines', 'sha1': 'ef24098159b73b8d6312c9ba141b5db5dfe091e0', 'keep': ['17-21'], 'lettering': True, 'ended': '2011-01-01'},
    {'icao': 'PAA', 'iata': 'PA', 'name': 'Pan Am', 'sha1': '7ed3f3880a1ab38a38ad5c28c99539f4a62e76a8', 'ended': '1991-12-05'},
    {'icao': 'PAL', 'iata': 'PR', 'name': 'Philippine Airlines', 'sha1': '5a8606c98ff95cf541339cbc6d9b22d575399a2a', 'keep': ['18-20']},
    {'icao': 'PGT', 'iata': 'PC', 'name': 'Pegasus Airlines', 'sha1': 'bc19d4a2985c355eb3d959b5cc0c245954da16af', 'lettering': True},
    {'icao': 'PIA', 'iata': 'PK', 'name': 'Pakistan International Airlines', 'sha1': 'a93260b7fffc678c44aa4d291b1604b0d4c44059', 'keep': ['1', '2', '5-9'], 'dark': 'ink'},
    {'icao': 'POE', 'iata': 'PD', 'name': 'Porter Airlines', 'sha1': 'a1e67cf2c1fbd43c3eec345bb445e8a3d8ad74fb', 'lettering': True, 'iataOnly': 'airlines.json lists Porter Airlines only under IATA PD (no ICAO code); POE is its ICAO code per Wikipedia'},
    {'icao': 'QTR', 'iata': 'QR', 'name': 'Qatar Airways', 'sha1': '0b1b95f1d0ffa59f36d8fe9b6995898e84e5049a', 'lettering': True},
    {'icao': 'RAM', 'iata': 'AT', 'name': 'Royal Air Maroc', 'sha1': 'd5d4c5de9faca34aa6082bddf5dbb48ed90ffd83', 'region': [0, 0, 2500, 1200], 'split': True},
    {'icao': 'RBG', 'iata': 'E5', 'name': 'Air Arabia Egypt', 'src': 'ABY.svg', 'sha1': '8e448d3b676eebe4a5a4df6bad2f71c2c6fdbced', 'lettering': True},
    {'icao': 'RUK', 'iata': 'RK', 'name': 'Ryanair UK', 'src': 'RYR.svg', 'sha1': 'a4ccdbfe7cdba50fe59b0a3c6490fa6d39c475be', 'lettering': True},
    {'icao': 'RXI', 'iata': 'RX', 'name': 'Riyadh Air', 'sha1': '57a0c026c56ad3c75c2daaf1a72e0606a0d34d7c', 'keep': ['0']},
    {'icao': 'RYR', 'iata': 'FR', 'name': 'Ryanair', 'sha1': 'a4ccdbfe7cdba50fe59b0a3c6490fa6d39c475be', 'lettering': True},
    {'icao': 'SAA', 'iata': 'SA', 'name': 'South African Airways', 'sha1': 'b2cb9201bdb2026b41d014eae56f208556df5ca5', 'region': [200, 0, 495, 190], 'dark': 'plain'},
    {'icao': 'SAB', 'iata': 'SN', 'name': 'Sabena', 'sha1': '1866987d7819a8e3c1691ea805a98d035b5645f5', 'keep': ['6', '7'], 'ended': '2001-11-07'},
    {'icao': 'SAS', 'iata': 'SK', 'name': 'Scandinavian Airlines', 'sha1': '9143a08edc687dbdcefb7406703b96ec52b21346', 'lettering': True},
    {'icao': 'SBI', 'iata': 'S7', 'name': 'S7 Airlines', 'sha1': 'bdce398af258d04e60c1b2447959b664f798855c', 'keep': ['8', '9'], 'iataOnly': 'airlines.json lists S7 Airlines only under IATA S7 (no ICAO code); SBI is its ICAO code per Wikipedia/Wikidata'},
    {'icao': 'SIA', 'iata': 'SQ', 'name': 'Singapore Airlines', 'sha1': '0ee331f5c78bdc6c2c303a4978138d8f5431e8c7', 'lettering': True, 'dark': 'disc'},
    {'icao': 'SNJ', 'iata': '6J', 'name': 'Solaseed Air', 'sha1': '444cce8eb9e9c3c1c47503cde0c1dd6ad44e2218', 'keep': ['1', '2']},
    {'icao': 'SVA', 'iata': 'SV', 'name': 'Saudia', 'sha1': '3ec93d49f582cacb498478227e359c816d8ab848', 'lettering': True},
    {'icao': 'SWA', 'iata': 'WN', 'name': 'Southwest Airlines', 'sha1': '72970fa272aef1add7381e4431f5b255acff251e', 'keep': ['1-4']},
    {'icao': 'SWR', 'iata': 'LX', 'name': 'Swiss International Air Lines', 'sha1': '154b503e4e8ac0fae0aa1103fcb8cdc4233fe364', 'region': [0, 0, 47, 35]},
    {'icao': 'SWR', 'iata': 'SR', 'name': 'Swissair', 'src': 'SWR-Swissair.svg', 'sha1': 'c1208b692626ee663f2b34ad260048f82b5b3eaa', 'drop': ['0'], 'lettering': True, 'ended': '2002-04-01', 'dated': True},
    {'icao': 'SXS', 'iata': 'XQ', 'name': 'Sun Express', 'sha1': '5cb53c9599669fe9571edb4583ea87fc89bdb151', 'keep': ['10-18']},
    {'icao': 'TAM', 'iata': 'JJ', 'name': 'LATAM Brasil', 'src': 'LAN.svg', 'sha1': '2d63b9c5ed294e9f9a451e57f47ab93c9d293f24', 'keep': ['5-11']},
    {'icao': 'TAP', 'iata': 'TP', 'name': 'TAP Portugal', 'sha1': 'd09466f7763a70a3f4af4860209cc918d3307a19', 'keep': ['0-3'], 'lettering': True},
    {'icao': 'TAX', 'iata': 'XJ', 'name': 'Thai AirAsia X', 'src': 'XAX.svg', 'sha1': 'b65d8822199f6047409cc2969d7408d8b9365276', 'lettering': True},
    {'icao': 'TFL', 'iata': 'OR', 'name': 'TUI Airlines Netherlands', 'src': 'BLX.svg', 'sha1': '6df7ed1783cd94393264f68993196c760035933a', 'keep': ['9', '10']},
    {'icao': 'THA', 'iata': 'TG', 'name': 'Thai Airways', 'sha1': 'a1adb62bec9f483026c7fb9661feb564386a6c09', 'region': [0, 0, 110, 101], 'dark': 'plain'},
    {'icao': 'THY', 'iata': 'TK', 'name': 'Turkish Airlines', 'sha1': '5d542504a0d353979cb4c1c30f892a8c91bc9835', 'keep': ['#g32']},
    {'icao': 'TKJ', 'iata': 'VF', 'name': 'AJet', 'sha1': '251aaccf819278752c2da9d4b1f6e971a4e04387', 'keep': ['3-6']},
    {'icao': 'TRA', 'iata': 'HV', 'name': 'Transavia', 'sha1': '522aa9cf55403a9ebfc175e3339b0fa9a1c42394', 'lettering': True},
    {'icao': 'TRS', 'iata': 'FL', 'name': 'AirTran Airways', 'sha1': '5299ad3c64605f385f4cde8ddba24379dd65768c', 'drop': ['1'], 'ended': '2015-01-01'},
    {'icao': 'TSC', 'iata': 'TS', 'name': 'Air Transat', 'sha1': '1b4a2135a25b733dbfad6e67610fc73b766eaadd', 'keep': ['2', '3']},
    {'icao': 'TSO', 'iata': 'UN', 'name': 'Transaero Airlines', 'sha1': 'f95da3e9950f258b92f0ca5045317a0e34158074', 'lettering': True, 'ended': '2015-10-26'},
    {'icao': 'TVF', 'iata': 'TO', 'name': 'Transavia', 'src': 'TRA.svg', 'sha1': '522aa9cf55403a9ebfc175e3339b0fa9a1c42394', 'lettering': True},
    {'icao': 'TWA', 'iata': 'TW', 'name': 'Trans World Airlines', 'sha1': 'dcb7475d2140534d63a1666ba34d796730a363c6', 'lettering': True, 'ended': '2002-01-01', 'dated': True},
    {'icao': 'UAE', 'iata': 'EK', 'name': 'Emirates', 'sha1': '37b2377d8443390297a1cf0633393328f131f07f', 'region': [0, 0, 255, 133], 'split': True},
    {'icao': 'USA', 'iata': 'US', 'name': 'US Airways', 'src': 'AWE.svg', 'sha1': 'ae7e7c5645feaea34dae8640db08f8886096c2f1', 'keep': ['10-15'], 'ended': '2008-09-01'},
    {'icao': 'VIR', 'iata': 'VS', 'name': 'Virgin Atlantic', 'sha1': '266934c1b22cea02df96fe93d189f32bd240ea3e', 'lettering': True},
    {'icao': 'VLG', 'iata': 'VY', 'name': 'Vueling', 'sha1': '023cf698f6d0ba4adbce0bc9940b0c07820ca923', 'lettering': True},
    {'icao': 'VOI', 'iata': 'Y4', 'name': 'Volaris', 'sha1': '9f5eb21784420fab3aaa0096b2d4ee1deb3b6522', 'keep': ['1-17']},
    {'icao': 'VRD', 'iata': 'VX', 'name': 'Virgin America ', 'sha1': '6b44c0c4161eaca83ee5f97a189ed38afb9c3531', 'keep': ['0'], 'ended': '2018-04-25'},
    {'icao': 'VRG', 'iata': 'RG', 'name': 'Varig', 'sha1': 'd169a5237a2d742a00f4c255054cfc97cc88238f', 'lettering': True, 'ended': '2007-01-01'},
    {'icao': 'VSV', 'iata': 'DV', 'name': 'SCAT', 'sha1': 'e8d34e8068b52ec30900e664b4a3ef9ee4cee005', 'region': [0, 0, 140, 129], 'split': True},
    {'icao': 'VXP', 'iata': 'XP', 'name': 'Avelo Airlines', 'sha1': 'ed815adf741d09534a24b3edb5eeaac91712ec40', 'keep': ['0', '1', '3']},
    {'icao': 'WJA', 'iata': 'WS', 'name': 'Westjet', 'sha1': 'c12af7bbd291cb67cc4c71cbf38d2942a7895dfa', 'lettering': True},
    {'icao': 'WMT', 'iata': 'W4', 'name': 'Wizz Air', 'src': 'WZZ.svg', 'sha1': 'a7b1c2a5ea49df90b2fca8a8fce4764db6ed03a6', 'lettering': True, 'dark': 'ink'},
    {'icao': 'WOW', 'iata': 'WW', 'name': 'WOW Air ehf', 'sha1': '1a43b570cea4624fe2879db4f9fb25726c4ab870', 'lettering': True, 'ended': '2019-03-29'},
    {'icao': 'WUK', 'iata': 'W9', 'name': 'Wizz Air', 'src': 'WZZ.svg', 'sha1': 'a7b1c2a5ea49df90b2fca8a8fce4764db6ed03a6', 'lettering': True, 'dark': 'ink'},
    {'icao': 'WZZ', 'iata': 'W6', 'name': 'Wizz Air', 'sha1': 'a7b1c2a5ea49df90b2fca8a8fce4764db6ed03a6', 'lettering': True, 'dark': 'ink'},
    {'icao': 'XAX', 'iata': 'D7', 'name': 'AirAsia X', 'sha1': 'b65d8822199f6047409cc2969d7408d8b9365276', 'lettering': True},
]

# --------------------------------------------------------------------------
# Colours

NAMED = dict(x.split(':') for x in (
    'aliceblue:f0f8ff antiquewhite:faebd7 aqua:00ffff aquamarine:7fffd4 azure:f0ffff beige:f5f5dc '
    'bisque:ffe4c4 black:000000 blanchedalmond:ffebcd blue:0000ff blueviolet:8a2be2 brown:a52a2a '
    'burlywood:deb887 cadetblue:5f9ea0 chartreuse:7fff00 chocolate:d2691e coral:ff7f50 '
    'cornflowerblue:6495ed cornsilk:fff8dc crimson:dc143c cyan:00ffff darkblue:00008b darkcyan:008b8b '
    'darkgoldenrod:b8860b darkgray:a9a9a9 darkgreen:006400 darkgrey:a9a9a9 darkkhaki:bdb76b '
    'darkmagenta:8b008b darkolivegreen:556b2f darkorange:ff8c00 darkorchid:9932cc darkred:8b0000 '
    'darksalmon:e9967a darkseagreen:8fbc8f darkslateblue:483d8b darkslategray:2f4f4f '
    'darkslategrey:2f4f4f darkturquoise:00ced1 darkviolet:9400d3 deeppink:ff1493 deepskyblue:00bfff '
    'dimgray:696969 dimgrey:696969 dodgerblue:1e90ff firebrick:b22222 floralwhite:fffaf0 '
    'forestgreen:228b22 fuchsia:ff00ff gainsboro:dcdcdc ghostwhite:f8f8ff gold:ffd700 goldenrod:daa520 '
    'gray:808080 grey:808080 green:008000 greenyellow:adff2f honeydew:f0fff0 hotpink:ff69b4 '
    'indianred:cd5c5c indigo:4b0082 ivory:fffff0 khaki:f0e68c lavender:e6e6fa lavenderblush:fff0f5 '
    'lawngreen:7cfc00 lemonchiffon:fffacd lightblue:add8e6 lightcoral:f08080 lightcyan:e0ffff '
    'lightgoldenrodyellow:fafad2 lightgray:d3d3d3 lightgreen:90ee90 lightgrey:d3d3d3 lightpink:ffb6c1 '
    'lightsalmon:ffa07a lightseagreen:20b2aa lightskyblue:87cefa lightslategray:778899 '
    'lightslategrey:778899 lightsteelblue:b0c4de lightyellow:ffffe0 lime:00ff00 limegreen:32cd32 '
    'linen:faf0e6 magenta:ff00ff maroon:800000 mediumaquamarine:66cdaa mediumblue:0000cd '
    'mediumorchid:ba55d3 mediumpurple:9370db mediumseagreen:3cb371 mediumslateblue:7b68ee '
    'mediumspringgreen:00fa9a mediumturquoise:48d1cc mediumvioletred:c71585 midnightblue:191970 '
    'mintcream:f5fffa mistyrose:ffe4e1 moccasin:ffe4b5 navajowhite:ffdead navy:000080 oldlace:fdf5e6 '
    'olive:808000 olivedrab:6b8e23 orange:ffa500 orangered:ff4500 orchid:da70d6 palegoldenrod:eee8aa '
    'palegreen:98fb98 paleturquoise:afeeee palevioletred:db7093 papayawhip:ffefd5 peachpuff:ffdab9 '
    'peru:cd853f pink:ffc0cb plum:dda0dd powderblue:b0e0e6 purple:800080 rebeccapurple:663399 '
    'red:ff0000 rosybrown:bc8f8f royalblue:4169e1 saddlebrown:8b4513 salmon:fa8072 sandybrown:f4a460 '
    'seagreen:2e8b57 seashell:fff5ee sienna:a0522d silver:c0c0c0 skyblue:87ceeb slateblue:6a5acd '
    'slategray:708090 slategrey:708090 snow:fffafa springgreen:00ff7f steelblue:4682b4 tan:d2b48c '
    'teal:008080 thistle:d8bfd8 tomato:ff6347 turquoise:40e0d0 violet:ee82ee wheat:f5deb3 '
    'white:ffffff whitesmoke:f5f5f5 yellow:ffff00 yellowgreen:9acd32').split())


def parse_color(s, current=None):
    """Return (r, g, b, a) with 0..255 ints and alpha 0..1, None for 'none', or 'url'."""
    s = s.strip()
    low = s.lower()
    if low in ('none', 'transparent', ''):
        return None
    if low == 'currentcolor':
        return current if current is not None else (0, 0, 0, 1.0)
    if low.startswith('#'):
        h = low[1:]
        if len(h) in (3, 4):
            h = ''.join(c * 2 for c in h)
        if len(h) == 6 and re.fullmatch(r'[0-9a-f]{6}', h):
            return (int(h[0:2], 16), int(h[2:4], 16), int(h[4:6], 16), 1.0)
        if len(h) == 8 and re.fullmatch(r'[0-9a-f]{8}', h):
            return (int(h[0:2], 16), int(h[2:4], 16), int(h[4:6], 16), int(h[6:8], 16) / 255.0)
        return (0, 0, 0, 1.0)
    m = re.fullmatch(r'rgba?\(([^)]*)\)', low)
    if m:
        parts = [p.strip() for p in re.split(r'[\s,/]+', m.group(1).strip()) if p.strip()]
        rgb = []
        for p in parts[:3]:
            v = float(p[:-1]) * 2.55 if p.endswith('%') else float(p)
            rgb.append(max(0, min(255, int(round(v)))))
        a = 1.0
        if len(parts) > 3:
            p = parts[3]
            a = float(p[:-1]) / 100 if p.endswith('%') else float(p)
        return (rgb[0], rgb[1], rgb[2], max(0.0, min(1.0, a)))
    if low in NAMED:
        h = NAMED[low]
        return (int(h[0:2], 16), int(h[2:4], 16), int(h[4:6], 16), 1.0)
    return (0, 0, 0, 1.0)


def color_hex(rgb, alpha):
    a = int(round(max(0.0, min(1.0, alpha)) * 255))
    if a >= 255:
        return '#%02X%02X%02X' % rgb
    return '#%02X%02X%02X%02X' % ((a,) + tuple(rgb))


# --------------------------------------------------------------------------
# Transforms: (a, b, c, d, e, f) maps x, y to a*x + c*y + e, b*x + d*y + f

IDENT = (1.0, 0.0, 0.0, 1.0, 0.0, 0.0)


def mul(m, n):
    """m after n."""
    a, b, c, d, e, f = m
    A, B, C, D, E, F = n
    return (a * A + c * B, b * A + d * B, a * C + c * D, b * C + d * D,
            a * E + c * F + e, b * E + d * F + f)


def apply(m, x, y):
    return (m[0] * x + m[2] * y + m[4], m[1] * x + m[3] * y + m[5])


NUM = r'[-+]?(?:\d+\.?\d*|\.\d+)(?:[eE][-+]?\d+)?'


def nums(s):
    return [float(v) for v in re.findall(NUM, s or '')]


def parse_transform(s):
    m = IDENT
    for name, args in re.findall(r'(matrix|translate|scale|rotate|skewX|skewY)\s*\(([^)]*)\)', s or ''):
        v = nums(args)
        if name == 'matrix' and len(v) == 6:
            t = tuple(v)
        elif name == 'translate' and v:
            t = (1, 0, 0, 1, v[0], v[1] if len(v) > 1 else 0)
        elif name == 'scale' and v:
            t = (v[0], 0, 0, v[1] if len(v) > 1 else v[0], 0, 0)
        elif name == 'rotate' and v:
            r = math.radians(v[0])
            t = (math.cos(r), math.sin(r), -math.sin(r), math.cos(r), 0, 0)
            if len(v) == 3:
                t = mul((1, 0, 0, 1, v[1], v[2]), mul(t, (1, 0, 0, 1, -v[1], -v[2])))
        elif name == 'skewX' and v:
            t = (1, 0, math.tan(math.radians(v[0])), 1, 0, 0)
        elif name == 'skewY' and v:
            t = (1, math.tan(math.radians(v[0])), 0, 1, 0, 0)
        else:
            continue
        m = mul(m, tuple(float(x) for x in t))
    return m


# --------------------------------------------------------------------------
# Path data -> absolute segments ('M', x, y) ('L', x, y) ('C', ...6) ('Q', ...4) ('Z',)

ARGC = {'M': 2, 'L': 2, 'H': 1, 'V': 1, 'C': 6, 'S': 4, 'Q': 4, 'T': 2, 'A': 7, 'Z': 0}
NUM_RE = re.compile(NUM)


def tokenize_path(d):
    out = []
    i, n = 0, len(d)
    cmd = None
    while True:
        while i < n and d[i] in ' \t\r\n,':
            i += 1
        if i >= n:
            break
        ch = d[i]
        if ch.upper() in ARGC:
            cmd = ch
            i += 1
            if cmd in 'Zz':
                out.append(('Z', []))
                continue
        elif cmd is None or cmd in 'Zz':
            break
        args = []
        for k in range(ARGC[cmd.upper()]):
            while i < n and d[i] in ' \t\r\n,':
                i += 1
            if cmd in 'Aa' and k in (3, 4):
                if i < n and d[i] in '01':
                    args.append(float(d[i]))
                    i += 1
                    continue
                return out
            m = NUM_RE.match(d, i)
            if not m:
                return out
            args.append(float(m.group(0)))
            i = m.end()
        out.append((cmd, args))
        if cmd == 'M':
            cmd = 'L'
        elif cmd == 'm':
            cmd = 'l'
    return out


def arc_to_cubics(x1, y1, rx, ry, phi, large, sweep, x2, y2):
    """SVG elliptical arc -> list of cubic segments (each 6 numbers)."""
    if x1 == x2 and y1 == y2:
        return []
    rx, ry = abs(rx), abs(ry)
    if rx == 0 or ry == 0:
        return [('L', x2, y2)]
    p = math.radians(phi % 360)
    cp, sp = math.cos(p), math.sin(p)
    dx, dy = (x1 - x2) / 2, (y1 - y2) / 2
    x1p = cp * dx + sp * dy
    y1p = -sp * dx + cp * dy
    lam = (x1p * x1p) / (rx * rx) + (y1p * y1p) / (ry * ry)
    if lam > 1:
        s = math.sqrt(lam)
        rx, ry = rx * s, ry * s
    num = rx * rx * ry * ry - rx * rx * y1p * y1p - ry * ry * x1p * x1p
    den = rx * rx * y1p * y1p + ry * ry * x1p * x1p
    co = math.sqrt(max(0.0, num / den)) if den else 0.0
    if large == sweep:
        co = -co
    cxp = co * rx * y1p / ry
    cyp = -co * ry * x1p / rx
    cx = cp * cxp - sp * cyp + (x1 + x2) / 2
    cy = sp * cxp + cp * cyp + (y1 + y2) / 2

    def ang(ux, uy, vx, vy):
        a = math.atan2(ux * vy - uy * vx, ux * vx + uy * vy)
        return a

    t1 = ang(1, 0, (x1p - cxp) / rx, (y1p - cyp) / ry)
    dt = ang((x1p - cxp) / rx, (y1p - cyp) / ry, (-x1p - cxp) / rx, (-y1p - cyp) / ry)
    if not sweep and dt > 0:
        dt -= 2 * math.pi
    elif sweep and dt < 0:
        dt += 2 * math.pi
    nseg = max(1, int(math.ceil(abs(dt) / (math.pi / 2) - 1e-9)))
    step = dt / nseg
    k = 4.0 / 3.0 * math.tan(step / 4)
    segs = []

    def pt(t):
        ct, st = math.cos(t), math.sin(t)
        return (cx + rx * ct * cp - ry * st * sp, cy + rx * ct * sp + ry * st * cp,
                -rx * st * cp - ry * ct * sp, -rx * st * sp + ry * ct * cp)

    t = t1
    for i in range(nseg):
        ax, ay, adx, ady = pt(t)
        bx, by, bdx, bdy = pt(t + step)
        if i == nseg - 1:
            bx, by = x2, y2
        segs.append(('C', ax + k * adx, ay + k * ady, bx - k * bdx, by - k * bdy, bx, by))
        t += step
    return segs


def path_to_abs(d):
    segs = []
    cx = cy = sx = sy = 0.0
    last_c = last_q = None
    closed = False
    for cmd, a in tokenize_path(d):
        up = cmd.upper()
        rel = cmd != up and up != 'Z'
        ox, oy = (cx, cy) if rel else (0.0, 0.0)
        if up != 'M' and up != 'Z' and closed:
            segs.append(('M', cx, cy))
        closed = False
        if up == 'M':
            cx, cy = a[0] + ox, a[1] + oy
            sx, sy = cx, cy
            segs.append(('M', cx, cy))
            last_c = last_q = None
        elif up == 'L':
            cx, cy = a[0] + ox, a[1] + oy
            segs.append(('L', cx, cy))
            last_c = last_q = None
        elif up == 'H':
            cx = a[0] + (ox if rel else 0.0)
            segs.append(('L', cx, cy))
            last_c = last_q = None
        elif up == 'V':
            cy = a[0] + (oy if rel else 0.0)
            segs.append(('L', cx, cy))
            last_c = last_q = None
        elif up == 'C':
            x1, y1, x2, y2, x, y = a[0] + ox, a[1] + oy, a[2] + ox, a[3] + oy, a[4] + ox, a[5] + oy
            segs.append(('C', x1, y1, x2, y2, x, y))
            last_c, last_q = (x2, y2), None
            cx, cy = x, y
        elif up == 'S':
            x1, y1 = (2 * cx - last_c[0], 2 * cy - last_c[1]) if last_c else (cx, cy)
            x2, y2, x, y = a[0] + ox, a[1] + oy, a[2] + ox, a[3] + oy
            segs.append(('C', x1, y1, x2, y2, x, y))
            last_c, last_q = (x2, y2), None
            cx, cy = x, y
        elif up == 'Q':
            x1, y1, x, y = a[0] + ox, a[1] + oy, a[2] + ox, a[3] + oy
            segs.append(('Q', x1, y1, x, y))
            last_q, last_c = (x1, y1), None
            cx, cy = x, y
        elif up == 'T':
            x1, y1 = (2 * cx - last_q[0], 2 * cy - last_q[1]) if last_q else (cx, cy)
            x, y = a[0] + ox, a[1] + oy
            segs.append(('Q', x1, y1, x, y))
            last_q, last_c = (x1, y1), None
            cx, cy = x, y
        elif up == 'A':
            x, y = a[5] + ox, a[6] + oy
            segs.extend(arc_to_cubics(cx, cy, a[0], a[1], a[2], a[3], a[4], x, y))
            cx, cy = x, y
            last_c = last_q = None
        elif up == 'Z':
            if segs and segs[-1][0] != 'Z':
                segs.append(('Z',))
            cx, cy = sx, sy
            closed = True
            last_c = last_q = None
    return segs


def transform_segs(segs, m):
    out = []
    for s in segs:
        if s[0] == 'Z':
            out.append(s)
            continue
        v = []
        for i in range(1, len(s), 2):
            v.extend(apply(m, s[i], s[i + 1]))
        out.append((s[0],) + tuple(v))
    return out


def _extrema(p0, p1, p2, p3=None):
    """Parameter values in (0, 1) where a quadratic/cubic coordinate has extrema."""
    ts = []
    if p3 is None:
        den = p0 - 2 * p1 + p2
        if den:
            ts.append((p0 - p1) / den)
    else:
        a = -p0 + 3 * p1 - 3 * p2 + p3
        b = 2 * (p0 - 2 * p1 + p2)
        c = p1 - p0
        if abs(a) < 1e-12:
            if b:
                ts.append(-c / b)
        else:
            disc = b * b - 4 * a * c
            if disc >= 0:
                r = math.sqrt(disc)
                ts += [(-b + r) / (2 * a), (-b - r) / (2 * a)]
    return [t for t in ts if 0 < t < 1]


def bbox(segs):
    xs, ys = [], []
    cx = cy = 0.0
    for s in segs:
        if s[0] in 'ML':
            cx, cy = s[1], s[2]
            xs.append(cx)
            ys.append(cy)
        elif s[0] == 'C':
            for pts, out, i0 in ((xs, xs, 0), (ys, ys, 1)):
                p = [(cx, cy)[i0], s[1 + i0], s[3 + i0], s[5 + i0]]
                out.append(p[3])
                for t in _extrema(*p):
                    u = 1 - t
                    out.append(u ** 3 * p[0] + 3 * u * u * t * p[1] + 3 * u * t * t * p[2] + t ** 3 * p[3])
            cx, cy = s[5], s[6]
        elif s[0] == 'Q':
            for out, i0 in ((xs, 0), (ys, 1)):
                p = [(cx, cy)[i0], s[1 + i0], s[3 + i0]]
                out.append(p[2])
                for t in _extrema(*p):
                    u = 1 - t
                    out.append(u * u * p[0] + 2 * u * t * p[1] + t * t * p[2])
            cx, cy = s[3], s[4]
    if not xs:
        return None
    return (min(xs), min(ys), max(xs), max(ys))


def fmt(v):
    s = '%.2f' % v
    s = s.rstrip('0').rstrip('.')
    return '0' if s in ('-0', '') else s


def path_string(segs):
    out = []
    for s in segs:
        out.append(s[0] + ' '.join(fmt(v) for v in s[1:]))
    return ''.join(out)


# --------------------------------------------------------------------------
# Styles

INHERITED = ('fill', 'fill-opacity', 'fill-rule', 'stroke', 'stroke-opacity', 'stroke-width',
             'visibility', 'color', 'stroke-dasharray')
OWN = ('opacity', 'display', 'clip-path', 'mask', 'stop-color', 'stop-opacity', 'filter')
PROPS = INHERITED + OWN
SVG_NS = 'http://www.w3.org/2000/svg'
XLINK = '{http://www.w3.org/1999/xlink}href'


def local(tag):
    return tag.rsplit('}', 1)[-1] if isinstance(tag, str) else ''


def parse_decls(s):
    out = {}
    for decl in (s or '').split(';'):
        if ':' in decl:
            k, v = decl.split(':', 1)
            v = v.replace('!important', '').strip()
            out[k.strip().lower()] = v
    return out


def parse_css(text):
    rules = []
    text = re.sub(r'/\*.*?\*/', '', text, flags=re.S)
    text = text.replace('<![CDATA[', '').replace(']]>', '')
    order = 0
    for sel, body in re.findall(r'([^{}]+)\{([^}]*)\}', text):
        decls = parse_decls(body)
        for one in sel.split(','):
            one = one.strip()
            if not one or one.startswith('@'):
                continue
            one = re.split(r'[\s>+~]+', one)[-1]  # descendant selectors: match on the last part only
            m = re.fullmatch(r'([a-zA-Z][\w-]*)?((?:[.#][\w-]+)*)', one)
            if not m:
                continue
            tag = m.group(1)
            parts = re.findall(r'([.#])([\w-]+)', m.group(2))
            spec = (sum(1 for p in parts if p[0] == '#'), sum(1 for p in parts if p[0] == '.'),
                    1 if tag else 0)
            rules.append((spec, order, tag, parts, decls))
            order += 1
    rules.sort(key=lambda r: (r[0], r[1]))
    return rules


def css_for(el, rules):
    out = {}
    if not rules:
        return out
    tag = local(el.tag)
    classes = (el.get('class') or '').split()
    eid = el.get('id')
    for spec, order, rtag, parts, decls in rules:
        if rtag and rtag != tag:
            continue
        ok = True
        for kind, name in parts:
            if kind == '.' and name not in classes:
                ok = False
            if kind == '#' and name != eid:
                ok = False
        if ok:
            out.update(decls)
    return out


# --------------------------------------------------------------------------
# Document walk

class Icon:
    def __init__(self, path):
        self.tree = ET.parse(path)
        self.root = self.tree.getroot()
        self.ids = {}
        for el in self.root.iter():
            if el.get('id'):
                self.ids.setdefault(el.get('id'), el)
        css = ''.join(''.join(el.itertext()) for el in self.root.iter() if local(el.tag) == 'style')
        self.rules = parse_css(css)
        vb = nums(self.root.get('viewBox'))
        if len(vb) == 4:
            self.vb = vb
        else:
            self.vb = [0, 0, self.length(self.root.get('width'), 100), self.length(self.root.get('height'), 100)]
        self.items = []
        self.notes = set()

    def length(self, s, default=0.0, axis=None):
        if s is None:
            return default
        s = s.strip()
        m = re.match(NUM, s)
        if not m:
            return default
        v = float(m.group(0))
        unit = s[m.end():].strip().lower()
        if unit == '%':
            ref = {'x': self.vb[2], 'y': self.vb[3]}.get(axis, math.hypot(self.vb[2], self.vb[3]) / math.sqrt(2)) \
                if hasattr(self, 'vb') else 100.0
            return v * ref / 100.0
        return v * {'': 1, 'px': 1, 'pt': 4 / 3, 'pc': 16, 'mm': 96 / 25.4, 'cm': 96 / 2.54,
                    'in': 96}.get(unit, 1)

    def style(self, el, parent):
        st = {k: parent[k] for k in INHERITED if k in parent}
        own = {}
        for k in PROPS:
            if el.get(k) is not None:
                own[k] = el.get(k).strip()
        own.update({k: v for k, v in css_for(el, self.rules).items() if k in PROPS})
        own.update({k: v for k, v in parse_decls(el.get('style')).items() if k in PROPS})
        for k, v in own.items():
            if v == 'inherit':
                if k in parent:
                    st[k] = parent[k]
            else:
                st[k] = v
        return st

    def paint(self, value, st, opacity, kind):
        """Resolve a fill/stroke value to '#..' or None."""
        if value is None:
            return None
        value = value.strip()
        current = parse_color(st.get('color', 'black'))
        m = re.match(r'url\(\s*[\'"]?#([^)\'"]+)[\'"]?\s*\)\s*(.*)', value)
        if m:
            grad = self.ids.get(m.group(1))
            col = self.gradient_color(grad) if grad is not None else None
            if col is None:
                fallback = m.group(2).strip()
                col = parse_color(fallback, current) if fallback else None
                if col is None:
                    return None
            else:
                self.grad = True
        else:
            col = parse_color(value, current)
            if col is None:
                return None
        alpha = col[3] * opacity * float(nums(st.get(kind + '-opacity', '1'))[0] if nums(st.get(kind + '-opacity', '1')) else 1)
        if alpha <= 0.004:
            return None
        return color_hex(col[:3], alpha)

    def gradient_color(self, grad):
        """Average colour of a gradient's stops (piecewise linear over 0..1)."""
        seen = set()
        g = grad
        stops = []
        while g is not None and id(g) not in seen:
            seen.add(id(g))
            stops = [s for s in g if local(s.tag) == 'stop']
            if stops:
                break
            href = g.get(XLINK) or g.get('href')
            g = self.ids.get(href[1:]) if href and href.startswith('#') else None
        if local(grad.tag) == 'pattern':
            return None
        if not stops:
            return None
        pts = []
        last = 0.0
        for s in stops:
            st = self.style(s, {})
            off = s.get('offset', '0').strip()
            o = float(off[:-1]) / 100 if off.endswith('%') else float(nums(off)[0] if nums(off) else 0)
            o = max(last, min(1.0, o))
            last = o
            c = parse_color(st.get('stop-color', 'black')) or (0, 0, 0, 0.0)
            so = nums(st.get('stop-opacity', '1'))
            pts.append((o, c[0], c[1], c[2], c[3] * (so[0] if so else 1.0)))
        if len(pts) == 1:
            p = pts[0]
            return (p[1], p[2], p[3], p[4])
        pts = [(0.0,) + pts[0][1:]] + pts + [(1.0,) + pts[-1][1:]]
        acc = [0.0] * 4
        for a, b in zip(pts, pts[1:]):
            w = b[0] - a[0]
            for i in range(4):
                acc[i] += w * (a[i + 1] + b[i + 1]) / 2
        return (int(round(acc[0])), int(round(acc[1])), int(round(acc[2])), acc[3])

    def shape_segs(self, el, tag):
        L = self.length
        if tag == 'path':
            return path_to_abs(el.get('d') or '')
        if tag == 'rect':
            x, y = L(el.get('x'), 0, 'x'), L(el.get('y'), 0, 'y')
            w, h = L(el.get('width'), 0, 'x'), L(el.get('height'), 0, 'y')
            if w <= 0 or h <= 0:
                return []
            rx, ry = el.get('rx'), el.get('ry')
            rx = L(rx, 0, 'x') if rx is not None else None
            ry = L(ry, 0, 'y') if ry is not None else None
            if rx is None:
                rx = ry or 0.0
            if ry is None:
                ry = rx
            rx, ry = min(rx, w / 2), min(ry, h / 2)
            if rx <= 0 or ry <= 0:
                return [('M', x, y), ('L', x + w, y), ('L', x + w, y + h), ('L', x, y + h), ('Z',)]
            d = ('M%r %r H%r A%r %r 0 0 1 %r %r V%r A%r %r 0 0 1 %r %r H%r A%r %r 0 0 1 %r %r V%r '
                 'A%r %r 0 0 1 %r %r Z' % (x + rx, y, x + w - rx, rx, ry, x + w, y + ry, y + h - ry, rx, ry,
                                           x + w - rx, y + h, x + rx, rx, ry, x, y + h - ry, y + ry, rx, ry,
                                           x + rx, y))
            return path_to_abs(d)
        if tag in ('circle', 'ellipse'):
            cx, cy = L(el.get('cx'), 0, 'x'), L(el.get('cy'), 0, 'y')
            if tag == 'circle':
                rx = ry = L(el.get('r'), 0)
            else:
                rx, ry = L(el.get('rx'), 0, 'x'), L(el.get('ry'), 0, 'y')
            if rx <= 0 or ry <= 0:
                return []
            d = 'M%r %r A%r %r 0 0 1 %r %r A%r %r 0 0 1 %r %r A%r %r 0 0 1 %r %r A%r %r 0 0 1 %r %r Z' % (
                cx + rx, cy, rx, ry, cx, cy + ry, rx, ry, cx - rx, cy, rx, ry, cx, cy - ry, rx, ry, cx + rx, cy)
            return path_to_abs(d)
        if tag == 'line':
            return [('M', L(el.get('x1'), 0, 'x'), L(el.get('y1'), 0, 'y')),
                    ('L', L(el.get('x2'), 0, 'x'), L(el.get('y2'), 0, 'y'))]
        if tag in ('polyline', 'polygon'):
            v = nums(el.get('points'))
            if len(v) < 4:
                return []
            segs = [('M', v[0], v[1])] + [('L', v[i], v[i + 1]) for i in range(2, len(v) - 1, 2)]
            if tag == 'polygon':
                segs.append(('Z',))
            return segs
        return []

    def clip_box(self, value, m):
        """Bounding box of a clip-path (in output coordinates), None when unknown."""
        mm = re.match(r'url\(\s*[\'"]?#([^)\'"]+)', value)
        cp = self.ids.get(mm.group(1)) if mm else None
        if cp is None or cp.get('clipPathUnits') == 'objectBoundingBox':
            return None
        m = mul(m, parse_transform(cp.get('transform')))
        boxes = []
        for child in cp.iter():
            t = local(child.tag)
            if t == 'use':
                href = child.get(XLINK) or child.get('href') or ''
                ref = self.ids.get(href[1:]) if href.startswith('#') else None
                if ref is None:
                    continue
                cm = mul(m, mul(parse_transform(child.get('transform')),
                                (1, 0, 0, 1, self.length(child.get('x'), 0, 'x'), self.length(child.get('y'), 0, 'y'))))
                child, t = ref, local(ref.tag)
                cm = mul(cm, parse_transform(child.get('transform')))
            else:
                cm = mul(m, parse_transform(child.get('transform')))
            if t in ('path', 'rect', 'circle', 'ellipse', 'polygon', 'polyline'):
                b = bbox(transform_segs(self.shape_segs(child, t), cm))
                if b:
                    boxes.append(b)
        if not boxes:
            return None
        return (min(b[0] for b in boxes), min(b[1] for b in boxes), max(b[2] for b in boxes), max(b[3] for b in boxes))

    def walk(self, el, ctm, pst, opacity, ids, depth=0, clipped=()):
        tag = local(el.tag)
        if tag in ('defs', 'clipPath', 'mask', 'symbol', 'marker', 'pattern', 'linearGradient',
                   'radialGradient', 'style', 'metadata', 'title', 'desc', 'script', 'foreignObject',
                   'filter') or depth > 40:
            return
        if not isinstance(el.tag, str) or (el.tag.startswith('{') and not el.tag.startswith('{' + SVG_NS)):
            return
        st = self.style(el, pst)
        if st.get('display', '').strip() == 'none':
            return
        op = nums(st.get('opacity', '1'))
        opacity = opacity * (op[0] if op else 1.0)
        if opacity <= 0.004:
            return
        if el.get('id'):
            ids = ids + (el.get('id'),)
        m = mul(ctm, parse_transform(el.get('transform')))
        if st.get('clip-path', 'none') != 'none':
            clipped = clipped + (self.clip_box(st['clip-path'], m),)
        if st.get('mask', 'none') != 'none':
            clipped = clipped + (None,)
        if tag in ('text', 'flowRoot'):
            self.notes.add('text dropped')
            return
        if tag == 'image':
            self.notes.add('raster image ignored')
            return
        if tag in ('svg', 'g', 'a', 'switch') or (tag == 'svg' and el is self.root):
            if tag == 'svg' and el is not self.root:
                x, y = self.length(el.get('x'), 0, 'x'), self.length(el.get('y'), 0, 'y')
                vb = nums(el.get('viewBox'))
                m = mul(m, (1, 0, 0, 1, x, y))
                if len(vb) == 4 and vb[2] > 0 and vb[3] > 0:
                    w = self.length(el.get('width'), vb[2], 'x')
                    h = self.length(el.get('height'), vb[3], 'y')
                    s = min(w / vb[2], h / vb[3])
                    m = mul(m, (s, 0, 0, s, -vb[0] * s + (w - vb[2] * s) / 2, -vb[1] * s + (h - vb[3] * s) / 2))
            for child in el:
                if tag == 'switch' and (not isinstance(child.tag, str) or local(child.tag) == 'foreignObject'
                                        or child.get('requiredExtensions') is not None):
                    continue
                self.walk(child, m, st, opacity, ids, depth + 1, clipped)
                if tag == 'switch':
                    break
            return
        if tag == 'use':
            href = el.get(XLINK) or el.get('href') or ''
            ref = self.ids.get(href[1:]) if href.startswith('#') else None
            if ref is None:
                return
            m = mul(m, (1, 0, 0, 1, self.length(el.get('x'), 0, 'x'), self.length(el.get('y'), 0, 'y')))
            if local(ref.tag) == 'symbol':
                for child in ref:
                    self.walk(child, m, self.style(ref, st), opacity, ids, depth + 1, clipped)
            else:
                self.walk(ref, m, st, opacity, ids, depth + 1, clipped)
            return
        if tag not in ('path', 'rect', 'circle', 'ellipse', 'line', 'polyline', 'polygon'):
            return
        if st.get('visibility', 'visible') in ('hidden', 'collapse'):
            return
        segs = self.shape_segs(el, tag)
        if not any(s[0] != 'M' for s in segs):
            return
        self.grad = False
        fill = self.paint(st.get('fill', 'black'), st, opacity, 'fill') if tag not in ('line',) else None
        stroke = self.paint(st.get('stroke', 'none'), st, opacity, 'stroke')
        sw = self.length(st.get('stroke-width', '1'), 1.0)
        if stroke is not None and sw <= 0:
            stroke = None
        if fill is None and stroke is None:
            return
        if stroke is not None and st.get('stroke-dasharray', 'none') not in ('none', ''):
            self.notes.add('dashed stroke drawn solid')
        segs = transform_segs(segs, m)
        scale = math.sqrt(abs(m[0] * m[3] - m[1] * m[2]))
        b = bbox(segs)
        tol = 0.01 * max(b[2] - b[0], b[3] - b[1], 1e-9) if b else 0
        cut = any(c is None or not b or c[0] > b[0] + tol or c[1] > b[1] + tol or c[2] < b[2] - tol
                  or c[3] < b[3] - tol for c in clipped)
        self.items.append({
            'segs': segs, 'fill': fill, 'stroke': stroke, 'sw': sw * scale,
            'evenOdd': st.get('fill-rule', 'nonzero').strip() == 'evenodd',
            'ids': ids, 'tag': tag, 'clipped': cut, 'bbox': b, 'grad': self.grad,
        })

    def visible_area(self):
        """The part of the root user space that the SVG shows (viewBox widened by 'meet')."""
        x, y, w, h = self.vb
        W, H = self.root.get('width'), self.root.get('height')
        par = (self.root.get('preserveAspectRatio') or '').strip()
        if W and H and '%' not in W + H and 'none' not in par and 'slice' not in par and w > 0 and h > 0:
            vw, vh = self.length(W, 0), self.length(H, 0)
            if vw > 0 and vh > 0:
                s = min(vw / w, vh / h)
                nw, nh = vw / s, vh / s
                x, y, w, h = x - (nw - w) / 2, y - (nh - h) / 2, nw, nh
        return (x, y, x + w, y + h)

    def run(self):
        self.walk(self.root, IDENT, {}, 1.0, ())
        x0, y0, x1, y1 = self.visible_area()
        seen = []
        for it in self.items:
            b = it['bbox']
            h = it['sw'] / 2 if it['stroke'] else 0.0
            if b and (b[2] + h < x0 or b[0] - h > x1 or b[3] + h < y0 or b[1] - h > y1):
                self.notes.add('element outside the image dropped')
                continue
            seen.append(it)
        self.items = seen
        for i, it in enumerate(self.items):
            it['n'] = i
        return self.items


def matches(item, sel):
    if sel.startswith('#'):
        return sel[1:] in item['ids']
    if '-' in sel:
        a, b = sel.split('-')
        return int(a) <= item['n'] <= int(b)
    return item['n'] == int(sel)


def build(cfg, debug_list=False):
    path = cfg.get('path') or os.path.join(SVG_DIR, cfg.get('src', cfg['icao'] + '.svg'))
    with open(path, 'rb') as f:
        data = f.read()
    sha = hashlib.sha1(data).hexdigest()
    if cfg.get('sha1') and sha != cfg['sha1']:
        raise SystemExit('%s: SHA-1 %s does not match CONFIG %s' % (path, sha, cfg['sha1']))
    icon = Icon(path)
    items = icon.run()
    if debug_list:
        print('viewBox', icon.vb, 'notes', sorted(icon.notes))
        for it in items:
            b = it['bbox']
            print('%3d %-8s fill=%-10s stroke=%-10s sw=%-6s %s clip=%s%s bbox=%s' % (
                it['n'], it['tag'], it['fill'], it['stroke'], fmt(it['sw']), '/'.join(it['ids'][-2:]),
                it['clipped'], ' gradient' if it['grad'] else '', ' '.join(fmt(v) for v in b) if b else None))
    keep = [it for it in items if not any(matches(it, s) for s in cfg.get('drop', []))]
    if cfg.get('keep'):
        keep = [it for it in keep if any(matches(it, s) for s in cfg['keep'])]
    if cfg.get('region'):
        x0, y0, x1, y1 = cfg['region']

        def inside(b):
            return b and x0 <= (b[0] + b[2]) / 2 <= x1 and y0 <= (b[1] + b[3]) / 2 <= y1

        if cfg.get('split'):
            # filter subpath by subpath (symbol and wordmark drawn as one path)
            out = []
            for it in keep:
                subs, cur = [], []
                for sg in it['segs']:
                    if sg[0] == 'M' and cur:
                        subs.append(cur)
                        cur = []
                    cur.append(sg)
                if cur:
                    subs.append(cur)
                segs = [sg for sub in subs if inside(bbox(sub)) for sg in sub]
                if segs:
                    out.append(dict(it, segs=segs, bbox=bbox(segs)))
            keep = out
        else:
            keep = [it for it in keep if inside(it['bbox'])]
    if not keep:
        raise SystemExit('%s: nothing left to draw' % cfg['icao'])
    boxes = []
    for it in keep:
        b = it['bbox']
        h = it['sw'] / 2 if it['stroke'] else 0.0
        boxes.append((b[0] - h, b[1] - h, b[2] + h, b[3] + h))
    x0 = min(b[0] for b in boxes)
    y0 = min(b[1] for b in boxes)
    x1 = max(b[2] for b in boxes)
    y1 = max(b[3] for b in boxes)
    s = (SIZE - 2 * MARGIN) / max(x1 - x0, y1 - y0)
    norm = (s, 0.0, 0.0, s, MARGIN - x0 * s, MARGIN - y0 * s)
    w = float(fmt((x1 - x0) * s + 2 * MARGIN))
    h = float(fmt((y1 - y0) * s + 2 * MARGIN))
    colors = cfg.get('colors', {})
    paths = []
    for it in keep:
        p = {'d': path_string(transform_segs(it['segs'], norm))}
        if it['fill']:
            p['fill'] = colors.get(it['fill'], it['fill'])
            p['evenOdd'] = it['evenOdd']
        if it['stroke']:
            p['stroke'] = colors.get(it['stroke'], it['stroke'])
            p['strokeWidth'] = float(fmt(it['sw'] * s))
        paths.append(p)
    out = {'icao': cfg['icao'], 'iata': cfg['iata'], 'name': cfg['name']}
    if cfg.get('dated'):
        if not cfg.get('ended'):
            raise SystemExit('%s: dated needs ended' % cfg['icao'])
        if cfg.get('since'):
            out['from'] = cfg['since']
        out['to'] = cfg['ended']
    if cfg.get('lettering'):
        out['lettering'] = True
    if cfg.get('dark'):
        if cfg['dark'] not in ('plain', 'disc', 'ink'):
            raise SystemExit('%s: dark must be plain, disc or ink' % cfg['icao'])
        out['dark'] = cfg['dark']
    out.update({'w': num(w), 'h': num(h), 'paths': paths})
    for p in paths:
        if 'strokeWidth' in p:
            p['strokeWidth'] = num(p['strokeWidth'])
    notes = set(icon.notes)
    if any(it['grad'] for it in keep):
        notes.add('gradient drawn as its average colour')
    return out, notes, sum(1 for it in keep if it['clipped'])


def num(v):
    return int(v) if float(v).is_integer() else v


def to_svg(icon):
    parts = ['<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 %s %s" width="%s" height="%s">'
             % (icon['w'], icon['h'], icon['w'] * 4, icon['h'] * 4)]
    for p in icon['paths']:
        attrs = ['d="%s"' % p['d']]
        for key, svgkey in (('fill', 'fill'), ('stroke', 'stroke')):
            c = p.get(key)
            if c is None:
                attrs.append('%s="none"' % svgkey)
                continue
            if len(c) == 9:
                attrs.append('%s="#%s" %s-opacity="%.3f"' % (svgkey, c[3:], svgkey, int(c[1:3], 16) / 255))
            else:
                attrs.append('%s="%s"' % (svgkey, c))
        if p.get('evenOdd'):
            attrs.append('fill-rule="evenodd"')
        if 'strokeWidth' in p:
            attrs.append('stroke-width="%s"' % p['strokeWidth'])
        parts.append('<path %s/>' % ' '.join(attrs))
    parts.append('</svg>')
    return '\n'.join(parts)


def main(argv):
    if '--list' in argv:
        code = argv[argv.index('--list') + 1]
        if code.endswith('.svg'):
            cfgs = [{'icao': 'XXX', 'iata': '', 'name': '', 'path': code}]
        else:
            cfgs = [c for c in CONFIG if c['icao'] == code] or [{'icao': code, 'iata': '', 'name': ''}]
        build(cfgs[0], debug_list=True)
        return
    svg_dir = argv[argv.index('--svg-dir') + 1] if '--svg-dir' in argv else None
    # Cross-check codes and names with the app's airline list (entries without validTo are current).
    current, iata_only, ended = {}, set(), {}
    if os.path.exists(AIRLINES):
        with open(AIRLINES, encoding='utf-8') as f:
            for a in json.load(f):
                if a.get('validTo'):
                    ended[(a.get('icao'), a.get('iata'), a.get('name'), a['validTo'])] = a.get('validFrom')
                elif a.get('icao'):
                    current.setdefault(a['icao'], []).append((a.get('iata'), a.get('name')))
                else:
                    iata_only.add((a.get('iata'), a.get('name')))
    icons = []
    for cfg in sorted(CONFIG, key=lambda c: c['icao']):
        if current and cfg.get('ended'):
            # an airline that no longer flies: its dated entry, and its codes must not be in current use
            if (cfg['icao'], cfg['iata'], cfg['name'], cfg['ended']) not in ended:
                print('warning: %s/%s %s ended %s is not in airlines.json' % (
                    cfg['icao'], cfg['iata'], cfg['name'], cfg['ended']))
            if cfg.get('dated'):
                cfg = dict(cfg, since=ended.get((cfg['icao'], cfg['iata'], cfg['name'], cfg['ended'])))
            else:
                if cfg['icao'] in current:
                    print('warning: ICAO %s now belongs to %s' % (cfg['icao'], current[cfg['icao']]))
                if any(i == cfg['iata'] for i, _ in iata_only):
                    print('warning: IATA %s is now used by an airline listed without an ICAO code' % cfg['iata'])
        elif current and cfg.get('iataOnly'):
            # listed without an ICAO code: the app finds these icons by IATA code
            if (cfg['iata'], cfg['name']) not in iata_only:
                print('warning: %s %s is not listed without an ICAO code in airlines.json' % (cfg['iata'], cfg['name']))
            if cfg['icao'] in current:
                print('warning: ICAO %s belongs to %s in airlines.json' % (cfg['icao'], current[cfg['icao']]))
            if any(c['iata'] == cfg['iata'] for c in CONFIG if c is not cfg):
                print('warning: IATA %s is used by another icon too' % cfg['iata'])
        elif current and (cfg['iata'], cfg['name']) not in current.get(cfg['icao'], []):
            print('warning: %s/%s %s does not match airlines.json %s' % (
                cfg['icao'], cfg['iata'], cfg['name'], current.get(cfg['icao'])))
        icon, notes, nclip = build(cfg)
        if nclip:
            notes = set(notes) | {'%d clipped element(s) drawn unclipped' % nclip}
        if notes and '-q' not in argv:
            print('%s: %s' % (cfg['icao'], ', '.join(sorted(notes))))
        icons.append(icon)
        if svg_dir:
            os.makedirs(svg_dir, exist_ok=True)
            with open(os.path.join(svg_dir, cfg['icao'] + '.svg'), 'w', encoding='utf-8') as f:
                f.write(to_svg(icon))
    lines = [json.dumps(i, ensure_ascii=False, separators=(',', ':')) for i in icons]
    text = '{"version":1,"icons":[\n' + ',\n'.join(lines) + '\n]}\n'
    with open(OUT, 'w', encoding='utf-8', newline='\n') as f:
        f.write(text)
    print('%d icons, %d bytes -> %s' % (len(icons), len(text.encode('utf-8')), os.path.normpath(OUT)))


if __name__ == '__main__':
    main(sys.argv[1:])
