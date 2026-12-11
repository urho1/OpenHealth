# OpenHealth

En privat allt-i-ett hälsoapp för Android. Garmin-klocka, kroppsvåg (Huawei CH100) och fasta i en och samma app. All data stannar i telefonen: inget konto, inget moln, ingen spårning.

## Tack till
OpenHealth bygger på arbetet från:
- [Gadgetbridge](https://codeberg.org/Freeyourgadget/Gadgetbridge) och alla dess bidragsgivare
- [Pulse](https://github.com/zoop-dev/pulse) av zoop (utgångspunkt, commit `4ef13c310cbc5b1879d10f55a758df4058683fc7`)
- [openScale](https://github.com/oliexdev/openScale) av oliexdev (GPLv3) – alla vågdrivrutiner i `com.health.openscale`, porterade med `tools/port_openscale.py`

## Licens
AGPL-3.0, samma som Gadgetbridge. Se [LICENSE](LICENSE).

## Ladda ner
Varje ändring byggs automatiskt under fliken **Actions** → senaste körningen → *OpenHealth-apk*.

## Signering
Testbyggena signeras med en fast debug-nyckel (`ci/debug.keystore`) så att nya versioner kan installeras ovanpå den gamla utan att data försvinner. Den nyckeln är offentlig och bara till för testbyggen. Riktiga releaser ska signeras med en privat nyckel.
