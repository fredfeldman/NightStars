// SPDX-FileCopyrightText: 2027 fredfeldman
// SPDX-License-Identifier: GPL-3.0-or-later

package com.nightstars.app

import java.io.InputStream

/** Anything that can be tapped, searched for and pointed at. */
sealed interface SkyObject {
    val title: String
}

class Star(
    val j2000: Vec3,
    val magnitude: Double,
    val colorIndex: Double,
    val name: String,
    val designation: String,
    val constellation: String,
) : SkyObject {
    override val title get() = name.ifEmpty { designation }
}

class Constellation(
    val name: String,
    val meaning: String,
    val labelAt: Vec3,
    val lines: List<List<Vec3>>,
) : SkyObject {
    override val title get() = name
}

class SolarBody(val body: Body) : SkyObject {
    override val title get() = body.label
}

/** [stars] is ordered brightest first. */
class Catalog(val stars: List<Star>, val constellations: List<Constellation>) {
    val bodies = Body.entries.map(::SolarBody)

    companion object {
        fun load(stars: InputStream, constellations: InputStream): Catalog {
            val names = HashMap<String, String>()
            val cons = rows(constellations).map { f ->
                names[f[0]] = f[1].removeSuffix(" Caput").removeSuffix(" Cauda")
                Constellation(f[1], f[2], Vec3.fromDegrees(f[3].toDouble(), f[4].toDouble()),
                    f[5].split(';').filter(String::isNotEmpty).map { line ->
                        line.split(' ').map { p ->
                            val (ra, dec) = p.split(',')
                            Vec3.fromDegrees(ra.toDouble(), dec.toDouble())
                        }
                    })
            }
            val list = rows(stars).map { f ->
                Star(Vec3.fromDegrees(f[0].toDouble(), f[1].toDouble()), f[2].toDouble(), f[3].toDouble(),
                    f[4], f[5], names[f[6]] ?: f[6])
            }
            return Catalog(list, cons)
        }

        private fun rows(s: InputStream) =
            s.bufferedReader().useLines { l -> l.filter(String::isNotEmpty).map { it.split('\t') }.toList() }
    }
}
