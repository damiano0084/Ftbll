package com.example.footballcompare

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.exp
import kotlin.math.max

data class FormationStats(
    val formation: String,
    val matches: Int,
    val goalsForAvg: Double,
    val goalsAgainstAvg: Double,
    val efficiencyIndex: Double // > 1.0 = skuteczniejsza niż bazowa średnia
)

data class TeamEvaluation(
    val id: Int,
    val name: String,
    val rank: Int,
    val score: Double,
    val avgGoalsFor: Double,
    val avgGoalsAgainst: Double,
    val homeGoalsForAvg: Double,
    val awayGoalsForAvg: Double,
    val primaryFormation: String,
    val formations: List<FormationStats>
)

data class MatchPrediction(
    val home: TeamEvaluation,
    val away: TeamEvaluation,
    val homeWinPct: Double,
    val drawPct: Double,
    val awayWinPct: Double,
    val expectedHomeGoals: Double,
    val expectedAwayGoals: Double
)

data class MultiSeasonData(
    val ranksBySeason: Map<Int, Map<Int, Int>>,
    val namesById: Map<Int, String>,
    val idsByLowerName: Map<String, Int>,
    val totalTeamsBySeason: Map<Int, Int>
)

private data class RawMatch(
    val season: Int,
    val isHome: Boolean,
    val oppId: Int,
    val gf: Int,
    val ga: Int,
    val formation: String
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    MatchPredictorScreen()
                }
            }
        }
    }
}

@Composable
fun MatchPredictorScreen() {
    val scope = rememberCoroutineScope()

    var homeInput by remember { mutableStateOf("Arsenal") }
    var awayInput by remember { mutableStateOf("Chelsea") }
    var leagueCode by remember { mutableStateOf("PL") }
    var apiKey by remember { mutableStateOf("") }
    var showSettings by remember { mutableStateOf(false) }

    var loading by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var prediction by remember { mutableStateOf<MatchPrediction?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("Analiza meczu + formacje", style = MaterialTheme.typography.headlineMedium)

        OutlinedTextField(
            value = homeInput,
            onValueChange = { homeInput = it },
            label = { Text("Gospodarz (nazwa lub ID)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        OutlinedTextField(
            value = awayInput,
            onValueChange = { awayInput = it },
            label = { Text("Gość (nazwa lub ID)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = leagueCode,
                onValueChange = { leagueCode = it.uppercase().trim() },
                label = { Text("Liga") },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            OutlinedButton(
                onClick = { showSettings = !showSettings },
                modifier = Modifier.alignByBaseline()
            ) {
                Text(if (showSettings) "Ukryj klucz" else "Klucz API")
            }
        }

        if (showSettings || apiKey.isBlank()) {
            OutlinedTextField(
                value = apiKey,
                onValueChange = { apiKey = it },
                label = { Text("X-Auth-Token (football-data.org)") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }

        Button(
            enabled = !loading,
            onClick = {
                if (apiKey.isBlank()) {
                    errorText = "Wpisz klucz API w polu X-Auth-Token."
                    return@Button
                }
                if (homeInput.isBlank() || awayInput.isBlank()) {
                    errorText = "Wpisz obie drużyny."
                    return@Button
                }
                loading = true
                errorText = null
                scope.launch {
                    try {
                        val res = withContext(Dispatchers.IO) {
                            analyzeMatch(
                                token = apiKey.trim(),
                                league = leagueCode.ifBlank { "PL" },
                                homeQuery = homeInput.trim(),
                                awayQuery = awayInput.trim(),
                                currentSeason = 2026
                            )
                        }
                        prediction = res
                    } catch (e: Exception) {
                        errorText = "Błąd: ${e.message ?: "nieznany"}"
                    } finally {
                        loading = false
                    }
                }
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(if (loading) "Analizuję (3 sezony + formacje)..." else "Analizuj mecz")
        }

        errorText?.let {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                Text(it, modifier = Modifier.padding(14.dp), color = MaterialTheme.colorScheme.onErrorContainer)
            }
        }

        prediction?.let { p ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${p.home.name} vs ${p.away.name}", style = MaterialTheme.typography.titleLarge)

                    Text("Szanse na wynik:", style = MaterialTheme.typography.titleSmall)
                    Text("• Wygrana gospodarza: ${fmtPct(p.homeWinPct)}")
                    Text("• Remis: ${fmtPct(p.drawPct)}")
                    Text("• Wygrana gościa (przegrana gospodarza): ${fmtPct(p.awayWinPct)}")

                    HorizontalDivider()

                    Text("Spodziewane bramki:", style = MaterialTheme.typography.titleSmall)
                    Text("• ${p.home.name} (${p.home.primaryFormation}): ${fmt1(p.expectedHomeGoals)} goli")
                    Text("• ${p.away.name} (${p.away.primaryFormation}): ${fmt1(p.expectedAwayGoals)} goli")

                    HorizontalDivider()

                    Text("Punkty oceny (3 sezony + formacje):", style = MaterialTheme.typography.titleSmall)
                    Text("• ${p.home.name} (#${p.home.rank}): ${fmt1(p.home.score)} pkt")
                    Text("• ${p.away.name} (#${p.away.rank}): ${fmt1(p.away.score)} pkt")

                    HorizontalDivider()

                    Text("Skuteczność formacji:", style = MaterialTheme.typography.titleSmall)
                    p.home.formations.take(3).forEach { f ->
                        Text("• ${p.home.name} [${f.formation}]: ${fmt1(f.goalsForAvg)} GF / ${fmt1(f.goalsAgainstAvg)} GA (${f.matches}m, idx ${fmt1(f.efficiencyIndex)})")
                    }
                    p.away.formations.take(3).forEach { f ->
                        Text("• ${p.away.name} [${f.formation}]: ${fmt1(f.goalsForAvg)} GF / ${fmt1(f.goalsAgainstAvg)} GA (${f.matches}m, idx ${fmt1(f.efficiencyIndex)})")
                    }
                }
            }
        }
    }
}

private fun httpGet(url: String, token: String): String {
    val conn = (URL(url).openConnection() as HttpURLConnection).apply {
        requestMethod = "GET"
        setRequestProperty("X-Auth-Token", token)
        connectTimeout = 15_000
        readTimeout = 15_000
    }
    return conn.inputStream.bufferedReader().use { it.readText() }
}

private fun seasonYearFromDate(utcDate: String, fallback: Int): Int {
    val y = utcDate.take(4).toIntOrNull() ?: return fallback
    val m = utcDate.drop(5).take(2).toIntOrNull() ?: return fallback
    return if (m >= 7) y else y - 1
}

private fun extractFormation(matchJson: JSONObject, isHome: Boolean): String {
    val key = if (isHome) "homeTeam" else "awayTeam"
    val teamObj = matchJson.optJSONObject(key)
    val formation = teamObj?.optString("formation", "")?.trim().orEmpty()
    return if (formation.isNotEmpty() && formation != "null") formation else "UNKNOWN"
}

private fun loadMultiSeasonData(token: String, league: String, currentSeason: Int): MultiSeasonData {
    val seasons = listOf(currentSeason, currentSeason - 1, currentSeason - 2)
    val ranksBySeason = mutableMapOf<Int, Map<Int, Int>>()
    val totalBySeason = mutableMapOf<Int, Int>()
    val namesById = mutableMapOf<Int, String>()
    val idsByLowerName = mutableMapOf<String, Int>()

    for (s in seasons) {
        try {
            val json = JSONObject(
                httpGet("https://api.football-data.org/v4/competitions/$league/standings?season=$s", token)
            )
            val table = json.getJSONArray("standings").getJSONObject(0).getJSONArray("table")
            val map = mutableMapOf<Int, Int>()
            for (i in 0 until table.length()) {
                val row = table.getJSONObject(i)
                val team = row.getJSONObject("team")
                val id = team.getInt("id")
                val name = team.getString("name")
                map[id] = row.getInt("position")
                namesById[id] = name
                idsByLowerName[name.lowercase()] = id
            }
            ranksBySeason[s] = map
            totalBySeason[s] = table.length().coerceAtLeast(2)
        } catch (_: Exception) {
            // Część historycznych sezonów może być niedostępna na darmowym planie.
        }
    }
    return MultiSeasonData(ranksBySeason, namesById, idsByLowerName, totalBySeason)
}

private fun resolveTeamId(query: String, data: MultiSeasonData): Int {
    query.toIntOrNull()?.let { return it }
    val q = query.lowercase()
    data.idsByLowerName[q]?.let { return it }
    val partial = data.idsByLowerName.entries.firstOrNull { it.key.contains(q) }
    return partial?.value ?: throw IllegalArgumentException("Nie znaleziono drużyny: $query")
}

private fun evaluateTeam(
    token: String,
    teamId: Int,
    data: MultiSeasonData,
    currentSeason: Int
): TeamEvaluation {
    val weights = mapOf(
        currentSeason to 1.0,
        currentSeason - 1 to 0.6,
        currentSeason - 2 to 0.35
    )

    val matchesJson = JSONObject(
        httpGet("https://api.football-data.org/v4/teams/$teamId/matches?status=FINISHED", token)
    )
    val arr = matchesJson.getJSONArray("matches")

    val rawMatches = mutableListOf<RawMatch>()
    for (i in 0 until arr.length()) {
        val m = arr.getJSONObject(i)
        val season = seasonYearFromDate(m.optString("utcDate"), currentSeason)
        if (!weights.containsKey(season)) continue

        val homeId = m.getJSONObject("homeTeam").getInt("id")
        val awayId = m.getJSONObject("awayTeam").getInt("id")
        val isHome = homeId == teamId
        val oppId = if (isHome) awayId else homeId

        val ft = m.getJSONObject("score").getJSONObject("fullTime")
        if (ft.isNull("home") || ft.isNull("away")) continue

        val gf = if (isHome) ft.getInt("home") else ft.getInt("away")
        val ga = if (isHome) ft.getInt("away") else ft.getInt("home")
        val formation = extractFormation(m, isHome)

        rawMatches.add(RawMatch(season, isHome, oppId, gf, ga, formation))
    }

    // 1. Bazowa skuteczność formacji (GF i GA na mecz)
    val byFormation = rawMatches.groupBy { it.formation }
    val baseAvgGf = rawMatches.map { it.gf }.average().takeIf { !it.isNaN() } ?: 1.2
    val baseAvgGa = rawMatches.map { it.ga }.average().takeIf { !it.isNaN() } ?: 1.2

    val formationStatsList = byFormation.map { (formation, list) ->
        val gfAvg = list.map { it.gf }.average()
        val gaAvg = list.map { it.ga }.average()
        val relAttack = (gfAvg / max(0.3, baseAvgGf))
        val relDefense = (baseAvgGa / max(0.3, gaAvg))
        val efficiency = (0.6 * relAttack + 0.4 * relDefense).coerceIn(0.70, 1.35)
        FormationStats(formation, list.size, gfAvg, gaAvg, efficiency)
    }.sortedByDescending { it.matches }

    val efficiencyByFormation = formationStatsList.associate { it.formation to it.efficiencyIndex }
    val primaryFormation = formationStatsList.firstOrNull { it.formation != "UNKNOWN" }?.formation
        ?: formationStatsList.firstOrNull()?.formation
        ?: "UNKNOWN"

    // 2. Punkty z meczów ważone pozycją rywala, sezonem i skutecznością formacji
    var score = 0.0
    var weightedMatches = 0.0
    var weightedGf = 0.0
    var weightedGa = 0.0
    var homeGfSum = 0.0
    var homeCount = 0.0
    var awayGfSum = 0.0
    var awayCount = 0.0

    for (rm in rawMatches) {
        val w = weights[rm.season] ?: continue
        val formEff = efficiencyByFormation[rm.formation] ?: 1.0
        val formMult = (0.80 + 0.25 * (formEff - 1.0)).coerceIn(0.80, 1.25)

        val ranks = data.ranksBySeason[rm.season] ?: data.ranksBySeason[currentSeason].orEmpty()
        val totalTeams = data.totalTeamsBySeason[rm.season] ?: 20
        val teamRank = ranks[teamId] ?: (totalTeams / 2)
        val oppRank = ranks[rm.oppId] ?: (totalTeams / 2)

        val diffRatio = (teamRank - oppRank).toDouble() / max(1, totalTeams - 1).toDouble()
        val mult = exp(1.05 * diffRatio).coerceIn(0.25, 3.5)

        if (rm.gf > rm.ga) {
            score += 30.0 * mult * w * formMult * if (rm.isHome) 1.0 else 1.25
        } else if (rm.gf < rm.ga) {
            score -= 15.0 * (1.0 / mult) * w * (2.0 - formMult) * if (rm.isHome) 1.15 else 1.0
        }
        score += rm.gf * 4.0 * mult * w * formMult * if (rm.isHome) 1.0 else 1.15

        weightedMatches += w
        weightedGf += rm.gf * w * formMult
        weightedGa += rm.ga * w * (2.0 - formMult)
        if (rm.isHome) {
            homeGfSum += rm.gf * w
            homeCount += w
        } else {
            awayGfSum += rm.gf * w
            awayCount += w
        }
    }

    for ((s, w) in weights) {
        val ranks = data.ranksBySeason[s] ?: continue
        val total = data.totalTeamsBySeason[s] ?: continue
        val pos = ranks[teamId] ?: continue
        score += ((total - pos + 1).toDouble() / total.toDouble()) * 25.0 * w
    }

    val denom = max(1.0, weightedMatches)
    return TeamEvaluation(
        id = teamId,
        name = data.namesById[teamId] ?: "Drużyna $teamId",
        rank = data.ranksBySeason[currentSeason]?.get(teamId) ?: 0,
        score = score,
        avgGoalsFor = weightedGf / denom,
        avgGoalsAgainst = weightedGa / denom,
        homeGoalsForAvg = if (homeCount > 0) homeGfSum / homeCount else weightedGf / denom,
        awayGoalsForAvg = if (awayCount > 0) awayGfSum / awayCount else weightedGf / denom,
        primaryFormation = primaryFormation,
        formations = formationStatsList
    )
}

private fun analyzeMatch(
    token: String,
    league: String,
    homeQuery: String,
    awayQuery: String,
    currentSeason: Int
): MatchPrediction {
    val data = loadMultiSeasonData(token, league, currentSeason)
    val homeId = resolveTeamId(homeQuery, data)
    val awayId = resolveTeamId(awayQuery, data)

    val home = evaluateTeam(token, homeId, data, currentSeason)
    val away = evaluateTeam(token, awayId, data, currentSeason)

    val homeFormEff = home.formations.firstOrNull { it.formation == home.primaryFormation }?.efficiencyIndex ?: 1.0
    val awayFormEff = away.formations.firstOrNull { it.formation == away.primaryFormation }?.efficiencyIndex ?: 1.0

    val expHomeGoals = (((home.homeGoalsForAvg + away.avgGoalsAgainst) / 2.0) * (0.85 + 0.15 * homeFormEff) * 1.06)
        .coerceIn(0.2, 5.5)
    val expAwayGoals = (((away.awayGoalsForAvg + home.avgGoalsAgainst) / 2.0) * (0.85 + 0.15 * awayFormEff) * 0.94)
        .coerceIn(0.2, 5.5)

    val formDiff = (homeFormEff - awayFormEff) * 0.35
    val ratingDiff = (home.score - away.score) / 180.0 + (expHomeGoals - expAwayGoals) * 0.45 + formDiff

    val homeRaw = exp(ratingDiff)
    val awayRaw = exp(-ratingDiff)
    val drawRaw = 0.58 * exp(-ratingDiff * ratingDiff * 1.4)
    val sum = homeRaw + awayRaw + drawRaw

    return MatchPrediction(
        home = home,
        away = away,
        homeWinPct = (homeRaw / sum) * 100.0,
        drawPct = (drawRaw / sum) * 100.0,
        awayWinPct = (awayRaw / sum) * 100.0,
        expectedHomeGoals = expHomeGoals,
        expectedAwayGoals = expAwayGoals
    )
}

private fun fmtPct(v: Double): String = "%.1f%%".format(v)
private fun fmt1(v: Double): String = "%.2f".format(v)
