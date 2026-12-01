# Fixes missing imports in ANY .kt file in your app
# Room + Compose + Android UI
import pathlib
import re

FIXES = {
    # --- Room / Database ---
    "Migration(": "import androidx.room.migration.Migration",
    "RoomDatabase": "import androidx.room.RoomDatabase",
    "@Database": "import androidx.room.Database",
    "@Entity": "import androidx.room.Entity",
    "@PrimaryKey": "import androidx.room.PrimaryKey",
    "@ColumnInfo": "import androidx.room.ColumnInfo",
    "@Dao": "import androidx.room.Dao",
    "@Query": "import androidx.room.Query",
    "@Insert": "import androidx.room.Insert",
    "@Update": "import androidx.room.Update",
    "@Delete": "import androidx.room.Delete",
    "@TypeConverter": "import androidx.room.TypeConverter",
    "@TypeConverters": "import androidx.room.TypeConverters",

    # --- Compose ---
    "@Composable": "import androidx.compose.runtime.Composable",
    "remember(": "import androidx.compose.runtime.remember",
    "mutableStateOf(": "import androidx.compose.runtime.mutableStateOf",
    "by remember": "import androidx.compose.runtime.getValue",
    "by remember": "import androidx.compose.runtime.setValue",
    "LaunchedEffect(": "import androidx.compose.runtime.LaunchedEffect",
    "collectAsState(": "import androidx.compose.runtime.collectAsState",

    # --- Compose UI ---
    "Modifier": "import androidx.compose.ui.Modifier",
    "Column(": "import androidx.compose.foundation.layout.Column",
    "Row(": "import androidx.compose.foundation.layout.Row",
    "Box(": "import androidx.compose.foundation.layout.Box",
    "Spacer(": "import androidx.compose.foundation.layout.Spacer",
    ".padding(": "import androidx.compose.foundation.layout.padding",
    "fillMaxSize(": "import androidx.compose.foundation.layout.fillMaxSize",
    "fillMaxWidth(": "import androidx.compose.foundation.layout.fillMaxWidth",
    "fillMaxHeight(": "import androidx.compose.foundation.layout.fillMaxHeight",
    ".clickable(": "import androidx.compose.foundation.clickable",
    "LazyColumn(": "import androidx.compose.foundation.lazy.LazyColumn",
    "LazyRow(": "import androidx.compose.foundation.lazy.LazyRow",
    "items(": "import androidx.compose.foundation.lazy.items",
    "verticalScroll(": "import androidx.compose.foundation.verticalScroll",
    "rememberScrollState(": "import androidx.compose.foundation.rememberScrollState",

    # --- Material 3 ---
    "MaterialTheme": "import androidx.compose.material3.MaterialTheme",
    "Text(": "import androidx.compose.material3.Text",
    "Button(": "import androidx.compose.material3.Button",
    "IconButton(": "import androidx.compose.material3.IconButton",
    "Icon(": "import androidx.compose.material3.Icon",
    "Scaffold(": "import androidx.compose.material3.Scaffold",
    "TopAppBar(": "import androidx.compose.material3.TopAppBar",
    "Card(": "import androidx.compose.material3.Card",
    "AlertDialog(": "import androidx.compose.material3.AlertDialog",
    "TextField(": "import androidx.compose.material3.TextField",
    "FloatingActionButton(": "import androidx.compose.material3.FloatingActionButton",
    "CircularProgressIndicator(": "import androidx.compose.material3.CircularProgressIndicator",

    # --- Android / Common ---
    "Intent(": "import android.content.Intent",
    "Bundle": "import android.os.Bundle",
    "Log.": "import android.util.Log",
    "Toast": "import android.widget.Toast",
}

# NOTE: duplicate key above is intentional - Python keeps last one,
# so we handle getValue/setValue separately below
EXTRA = [
    "import androidx.compose.runtime.getValue",
    "import androidx.compose.runtime.setValue",
]

for kt_file in pathlib.Path("app/src/main/java").rglob("*.kt"):
    text = kt_file.read_text()
    to_add = []

    for keyword, import_line in FIXES.items():
        if keyword in text and import_line not in text:
            to_add.append(import_line)

    # getValue/setValue only if you use `by` delegate
    if " by " in text and "remember" in text:
        for imp in EXTRA:
            if imp not in text and imp not in to_add:
                to_add.append(imp)

    if to_add:
        lines = text.splitlines()
        for i, line in enumerate(lines):
            if line.startswith("package "):
                # insert all at once, in order
                for j, imp in enumerate(to_add):
                    lines.insert(i + 1 + j, imp)
                break
        kt_file.write_text("\n".join(lines) + "\n")
        print(f"Fixed {kt_file.name}: added {len(to_add)} imports")

print("Done checking all .kt files")