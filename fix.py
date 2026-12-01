# Fixes missing imports + missing classes in ANY .kt file in your app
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
    # --- ViewModel / Hilt / Coroutines ---
    "ViewModel": "import androidx.lifecycle.ViewModel",
    "viewModelScope": "import androidx.lifecycle.viewModelScope",
    "HiltViewModel": "import dagger.hilt.android.lifecycle.HiltViewModel",
    "Inject": "import javax.inject.Inject",
    "Singleton": "import javax.inject.Singleton",
    "Provides": "import dagger.Provides",
    "Module": "import dagger.Module",
    "InstallIn": "import dagger.hilt.InstallIn",
    "SingletonComponent": "import dagger.hilt.components.SingletonComponent",
    "ApplicationContext": "import dagger.hilt.android.qualifiers.ApplicationContext",
    "Room": "import androidx.room.Room",
    "Flow": "import kotlinx.coroutines.flow.Flow",
    "StateFlow": "import kotlinx.coroutines.flow.StateFlow",
    "MutableStateFlow": "import kotlinx.coroutines.flow.MutableStateFlow",
}

EXTRA = [
    "import androidx.compose.runtime.getValue",
    "import androidx.compose.runtime.setValue",
]

ROOT = pathlib.Path(".")
SRC = pathlib.Path("app/src/main/java")
SKIP = {"build", ".gradle", ".git", ".idea"}

def all_kt():
    out = []
    for p in ROOT.rglob("*.kt"):
        if any(part in SKIP for part in p.parts):
            continue
        out.append(p)
    return out

# ---------- PART 1: YOUR OLD FIX - missing imports ----------
for kt_file in all_kt():
    text = kt_file.read_text(errors="ignore")
    to_add = []
    for keyword, import_line in FIXES.items():
        if keyword in text and import_line not in text:
            to_add.append(import_line)
    if " by " in text and "remember" in text:
        for imp in EXTRA:
            if imp not in text and imp not in to_add:
                to_add.append(imp)
    if to_add:
        lines = text.splitlines()
        for i, line in enumerate(lines):
            if line.startswith("package "):
                for j, imp in enumerate(sorted(set(to_add))):
                    lines.insert(i + 1 + j, imp)
                break
        kt_file.write_text("\n".join(lines) + "\n")
        print(f"Fixed imports {kt_file}: +{len(to_add)}")

# ---------- PART 2: NEW - create ANY missing class / path ----------
# 1. What classes already exist?
existing = {}  # ClassName -> package
all_text = ""
for f in all_kt():
    t = f.read_text(errors="ignore")
    all_text += t + "\n"
    pkg = re.search(r"package\s+([\w\.]+)", t)
    for m in re.finditer(r"(?:class|interface|object|data class)\s+(\w+)", t):
        existing[m.group(1)] = pkg.group(1) if pkg else ""

# 2. What classes are imported from YOUR app? e.g. import com.ewbible.app.data.xxx.MyClass
#    Those are the ones we can create. We ignore android.*, androidx.*, kotlinx.*, dagger.*, etc.
needed = {}  # ClassName -> full package
for m in re.finditer(r"import\s+(com\.ewbible[\w\.]*)\.(\w+)", all_text):
    pkg, cls = m.group(1), m.group(2)
    if cls not in existing:
        needed[cls] = pkg

# 3. Also: classes used with package prefix but never imported? e.g. AppDatabase in same file
#    Already covered by imports in most cases.

# Helpers to find your real entities/daos for AppDatabase
def find_annotated(ann):
    res = []
    for f in all_kt():
        t = f.read_text(errors="ignore")
        if ann not in t:
            continue
        pkg = re.search(r"package\s+([\w\.]+)", t)
        cls = re.search(rf"{re.escape(ann)}.*?class\s+(\w+)", t, re.DOTALL)
        if pkg and cls:
            res.append((pkg.group(1), cls.group(1)))
    return res

for cls, pkg in needed.items():
    path = SRC / pathlib.Path(*pkg.split(".")) / f"{cls}.kt"
    if path.exists():
        continue
    path.parent.mkdir(parents=True, exist_ok=True)

    # --- Choose template by name / folder ---
    lower_pkg = pkg.lower()
    if cls == "AppDatabase" or "database" in lower_pkg and cls.endswith("Database"):
        entities = find_annotated("@Entity")
        daos = find_annotated("@Dao")
        ent_imports = "\n".join(f"import {p}.{c}" for p, c in entities)
        dao_imports = "\n".join(f"import {p}.{c}" for p, c in daos)
        ent_list = ",\n        ".join(f"{c}::class" for _, c in entities)
        dao_fns = "\n".join(f"    abstract fun {c[0].lower()+c[1:]}(): {c}" for _, c in daos) or "    // Add DAOs here"
        content = f"""package {pkg}

import androidx.room.Database
import androidx.room.RoomDatabase
{ent_imports}
{dao_imports}

@Database(entities = [{ent_list}], version = 1, exportSchema = false)
abstract class {cls} : RoomDatabase() {{
{dao_fns}
}}
"""
    elif "dao" in lower_pkg or cls.endswith("Dao"):
        content = f"""package {pkg}

import androidx.room.Dao

@Dao
interface {cls} {{
}}
"""
    elif "entity" in lower_pkg or "model" in lower_pkg or "data" in lower_pkg:
        content = f"""package {pkg}

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity
data class {cls}(
    @PrimaryKey(autoGenerate = true) val id: Int = 0
)
"""
    elif "viewmodel" in lower_pkg or cls.endswith("ViewModel"):
        content = f"""package {pkg}

import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@HiltViewModel
class {cls} @Inject constructor() : ViewModel() {{
}}
"""
    elif "repository" in lower_pkg or cls.endswith("Repository"):
        content = f"""package {pkg}

import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class {cls} @Inject constructor() {{
}}
"""
    elif "di" in lower_pkg or cls.endswith("Module"):
        content = f"""package {pkg}

import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

@Module
@InstallIn(SingletonComponent::class)
object {cls} {{
}}
"""
    elif "screen" in lower_pkg or "ui" in lower_pkg:
        content = f"""package {pkg}

import androidx.compose.runtime.Composable

@Composable
fun {cls}() {{
}}
"""
    else:
        # Generic fallback - plain class, compiles always
        content = f"""package {pkg}

class {cls}
"""

    path.write_text(content)
    print(f"Created missing class {cls} -> {path}")

print("Done checking all .kt files")