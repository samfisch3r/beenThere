package com.beenthere.android.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.beenthere.android.R
import com.beenthere.android.ui.PlaceViewModel
import com.beenthere.android.utils.LocationUtils

data class CountryStat(
    val name: String,
    val flag: String,
    val cityCount: Int,
)

@Composable
fun CountriesScreen(viewModel: PlaceViewModel) {
    val places by viewModel.allPlaces.collectAsStateWithLifecycle()
    // Observe country boundaries so flag & country display names refresh once metadata loads
    val metadata by viewModel.countryBoundaries.collectAsStateWithLifecycle()

    val countryStats = remember(places, metadata) {
        places.groupBy { place -> LocationUtils.normalizeCountryName(place.countryName) }
            .asSequence()
            .map { (name, cityList) ->
                CountryStat(
                    name = name,
                    flag = LocationUtils.getFlagEmoji(name),
                    cityCount = cityList.size,
                )
            }
            .sortedBy { it.name }
            .toList()
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.visited_countries_title),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = countryStats.size.toString(),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
            )
        }

        if (countryStats.isEmpty()) {
            Box(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.empty_countries),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 24.dp),
                )
            }
        } else {
            LazyColumn(modifier = Modifier.weight(1f)) {
                items(countryStats, key = { it.name }) { stat ->
                    CountryItem(stat)
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
        }
    }
}

@Composable
fun CountryItem(stat: CountryStat) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stat.flag,
            fontSize = 24.sp,
            modifier = Modifier.padding(end = 16.dp),
        )
        Text(
            text = stat.name,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = pluralStringResource(R.plurals.city_count, stat.cityCount, stat.cityCount),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
