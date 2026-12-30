#!/usr/bin/env python3
"""Regenerate what the Android app takes from Atom-Shared.

The iOS app shows Atom-Shared's About Me, feedback and support pages. Android has its own screens,
filled with the same texts, links and pictures, which this script writes from the Atom-Shared
revision the Xcode project pins. It also copies the settings of the iOS feedback form.

    python3 scripts/sync-atom-shared.py            # write the generated files
    python3 scripts/sync-atom-shared.py --check    # fail when they are out of date
    python3 scripts/sync-atom-shared.py --source <Atom-Shared checkout>
"""

from __future__ import annotations

import argparse
import json
import re
import subprocess
import sys
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
PIN = REPO / "iOS/ZEPilot.xcodeproj/project.xcworkspace/xcshareddata/swiftpm/Package.resolved"
IOS_SETTINGS = REPO / "iOS/ZEPilot/Views/Settings/SharedPages.swift"
IOS_STRINGS = REPO / "iOS/ZEPilot/Localizable.xcstrings"
CACHE = REPO / ".build/atom-shared"
MAIN = REPO / "Android/app/src/main"
KOTLIN = MAIN / "kotlin/com/atom/zepilot/ui/about/AtomShared.kt"
RES = MAIN / "res"

APP = "zePilot"
# The other apps of the About Me page: their name in AboutMeApp and in Android resources.
RESOURCES = {"betterYouTube": "better_youtube", "bmsPilot": "bms_pilot", "eval": "eval", "refine": "refine"}

# The texts each page shows, and the Android string each one becomes. A text that Atom-Shared adds,
# removes or rewords stops the script, so that the Android screens never silently fall behind.
ABOUT = {
    "About Me": "atom_about_title",
    "Hi, I'm Atom!": "atom_about_greeting",
    "I'm an INSA Lyon student and the person behind %@.": "atom_about_intro",
    "Find me online": "atom_about_links",
    "Portfolio": "atom_about_portfolio",
    "My other apps": "atom_about_apps",
    "Thanks for giving %@ a try. A bug report, an idea, or a few kind words are always welcome!": "atom_about_thanks",
    "Say hello or share an idea": "atom_about_feedback",
}
SUPPORT = {
    "Support %@": "atom_support_title",
    "Thanks for using %@!": "atom_support_greeting",
    "I'm a student and I make this app on my own. If you like it, here's how you can help.": "atom_support_intro",
    "Spread the word": "atom_support_spread",
    "Share %@": "atom_support_share",
    "Star it on GitHub": "atom_support_star",
    "It's free, and it helps other people find the app.": "atom_support_free",
}
FEEDBACK = {
    "Feedback": "atom_feedback_title",
    "Your feedback": "atom_feedback_message",
    "Email address (optional)": "atom_feedback_address",
    "Your message and optional email address are sent to Formspree. Include an email address if you would like a reply.":
        "atom_feedback_sent_to",
    "Send": "atom_feedback_send",
    "Sending…": "atom_feedback_sending",
    "Feedback sending is not configured yet.": "atom_feedback_unconfigured",
    "Your feedback was accepted. Thank you!": "atom_feedback_success",
    "Could not send your feedback. Please try again.": "atom_feedback_failure",
    "Other ways to send feedback": "atom_feedback_other",
    "Open a GitHub Issue": "atom_feedback_issue",
    "Send an Email": "atom_feedback_email",
    "You can also open an issue on the app's public GitHub repository.": "atom_feedback_public",
    "Unable to Open Link": "atom_feedback_link_title",
    "Check that an app is available to open this link and try again.": "atom_feedback_link_text",
}
# Texts of the form that Android does not show: the label of its message field already names it, and
# the rest only appear for a repository or address that the app does not have.
FEEDBACK_UNUSED = {
    "Feedback message",
    "Could not prepare the GitHub link for this message.",
    "Could not prepare the email link for this message.",
    "The contact email is not configured yet.",
}

LITERAL = r'"((?:[^"\\]|\\.)*)"'


class Failure(Exception):
    pass


def require(condition: object, message: str) -> None:
    if not condition:
        raise Failure(message)


def git(*arguments: str, cwd: Path) -> str:
    result = subprocess.run(["git", *arguments], cwd=cwd, capture_output=True, text=True)
    require(result.returncode == 0, f"git {' '.join(arguments)} failed in {cwd}:\n{result.stderr.strip()}")
    return result.stdout.strip()


def package_pin() -> tuple[str, str]:
    require(PIN.is_file(), f"{PIN} is missing; run `xcodebuild -resolvePackageDependencies` first.")
    for pin in json.loads(PIN.read_text(encoding="utf-8")).get("pins", []):
        if pin.get("identity") == "atom-shared":
            revision = pin.get("state", {}).get("revision")
            require(revision, "The Atom-Shared pin in Package.resolved has no revision.")
            return pin["location"], revision
    raise Failure("Package.resolved has no atom-shared pin.")


def checkout(location: str, revision: str) -> Path:
    if not (CACHE / ".git").is_dir():
        CACHE.mkdir(parents=True, exist_ok=True)
        git("init", "--quiet", cwd=CACHE)
        git("remote", "add", "origin", location, cwd=CACHE)
    present = subprocess.run(["git", "cat-file", "-e", f"{revision}^{{commit}}"], cwd=CACHE, capture_output=True)
    if present.returncode != 0:
        git("fetch", "--quiet", "--depth", "1", "origin", revision, cwd=CACHE)
    git("checkout", "--quiet", "--force", revision, cwd=CACHE)
    return CACHE


def swift(path: Path) -> str:
    """A Swift file without its comment lines."""
    require(path.is_file(), f"{path} is missing.")
    return "\n".join(line for line in path.read_text(encoding="utf-8").splitlines() if not line.strip().startswith("//"))


def unescape(raw: str) -> str:
    escapes = {"n": "\n", "t": "\t", '"': '"', "\\": "\\", "'": "'"}
    return re.sub(r"\\(.)", lambda match: escapes.get(match.group(1), match.group(0)), raw)


def key_of(raw: str) -> str:
    """The key of a Swift literal in a string catalog: `\\(app.name)` is written `%@`."""
    require(raw.count("\\(") == raw.count("\\(app.name)"), f"“{raw}” interpolates something other than app.name.")
    return unescape(raw.replace("\\(app.name)", "%@"))


def closing_brace(text: str, opening: int) -> int:
    depth = 0
    for index in range(opening, len(text)):
        depth += {"{": 1, "}": -1}.get(text[index], 0)
        if depth == 0:
            return index
    raise Failure("Unbalanced braces.")


def without_other_apps(view: str) -> str:
    """The view as ZE Pilot sees it: the blocks its `if app …` conditions leave out are removed."""
    while True:
        found = re.search(r"if app (==|!=) \.(\w+)\s*\{", view)
        if not found:
            return view
        holds = (found.group(2) == APP) == (found.group(1) == "==")
        end = closing_brace(view, found.end() - 1)
        then, otherwise, after = view[found.end():end], "", end + 1
        alternative = re.compile(r"\s*else\s*\{").match(view, after)
        if alternative:
            last = closing_brace(view, alternative.end() - 1)
            otherwise, after = view[alternative.end():last], last + 1
        view = view[:found.start()] + (then if holds else otherwise) + view[after:]


def literals(view: str) -> set[str]:
    return {key_of(match.group(1)) for match in re.finditer(r"localized\(\s*" + LITERAL, view)}


def check_texts(found: set[str], expected: set[str], page: str) -> None:
    added, removed = sorted(found - expected), sorted(expected - found)
    require(not added, f"{page} has texts the Android screen does not show: {added}. Update the screen and this script.")
    require(not removed, f"{page} no longer has: {removed}. Update the screen and this script.")


def body_of(view: str, page: str) -> str:
    start = view.find("public var body: some View")
    require(start >= 0, f"{page} has no body.")
    end = view.find("private func localized", start)
    require(end >= 0, f"{page} has no localized function.")
    return view[start:end]


def app_cases(about: str) -> dict[str, dict[str, str]]:
    """Each AboutMeApp: its name, its repository and the page that presents it."""
    names = dict(re.findall(r'case \.(\w+): "([^"]+)"', about))
    repositories = dict(re.findall(r'case \.(\w+): URL\(string: "([^"]+)"\)', about))
    fallback = re.search(r'repository \?\? URL\(string: "([^"]+)"\)!', about)
    require(APP in names, f"AboutMeApp has no {APP} case.")
    require(fallback, "AboutMeApp.page no longer falls back to a literal URL.")
    return {
        case: {"name": name, "repository": repositories.get(case, ""), "page": repositories.get(case, fallback.group(1))}
        for case, name in names.items()
    }


def about_page(source: Path) -> tuple[dict, dict]:
    about = swift(source / "Sources/AtomShared/AboutMeView.swift")
    cases = app_cases(about)
    view = without_other_apps(body_of(about, "AboutMeView"))
    title = re.search(r"navigationTitle\(localized\(" + LITERAL, view)
    require(title, "AboutMeView has no title.")
    check_texts(literals(view), set(ABOUT), "AboutMeView")

    emoji = re.search(r'icon:\s*\{\s*Text\("' + r'([^"]+)' + r'"\)', view)
    require(emoji, "AboutMeView's greeting has no emoji.")
    require('Image("AboutMeLandscape", bundle: .module)' in view, "AboutMeView no longer shows AboutMeLandscape.")

    links = []
    addresses = list(re.finditer(r'Link\(destination: URL\(string: "([^"]+)"\)!\)', view))
    for index, address in enumerate(addresses):
        end = addresses[index + 1].start() if index + 1 < len(addresses) else len(view)
        label = re.search(r'(?:Text|Label)\("([^"]+)"', view[address.end():end])
        require(label, f"The link to {address.group(1)} has no label.")
        kind = label.group(1).split()[0].lower()
        image = "atom_github" if 'Image("GitHubLogo"' in view[address.end():end] else "ic_open_in_new"
        links.append((address.start(), {"id": kind, "label": label.group(1), "url": address.group(1), "icon": image}))
    preview = re.search(r"LinkPreview\(destination: PortfolioLink\.destination\(locale: locale\)", view)
    require(preview, "AboutMeView no longer links to the portfolio with LinkPreview.")
    links.append((preview.start(), {"id": "portfolio", "label": None, "url": None, "icon": "ic_open_in_new"}))
    require(len(addresses) + 1 == len(re.findall(r"\bLink\(destination:|\bLinkPreview\(", view)) - 1,
            "AboutMeView has a link this script does not understand.")

    apps = []
    calls = list(re.finditer(
        r'otherApp\(\s*"([^"]+)",\s*description: ' + LITERAL + r',\s*destination: AboutMeApp\.(\w+)\.page,\s*icon: "(\w+)"',
        view,
    ))
    # One more `otherApp(` than the calls: the function itself may follow the body.
    require(len(calls) == len(re.findall(r'\botherApp\(\s*"', view)), "AboutMeView has an app this script does not understand.")
    require(calls, "AboutMeView lists no other app.")
    for call in calls:
        case = call.group(3)
        require(case in RESOURCES, f"Unknown app {case}: add it to RESOURCES.")
        apps.append({
            "id": RESOURCES[case], "name": call.group(1), "description": key_of(call.group(2)),
            "url": cases[case]["page"], "image": call.group(4),
        })

    portfolio = swift(source / "Sources/AtomShared/PortfolioLink.swift")
    urls = dict(re.findall(r'static let (english|french) = URL\(string: "([^"]+)"\)', portfolio))
    require(set(urls) == {"english", "french"}, "PortfolioLink.swift no longer has an English and a French URL.")
    page = {
        "emoji": emoji.group(1),
        "links": [link for _, link in sorted(links, key=lambda item: item[0])],
        "apps": apps,
        "portfolio": urls,
    }
    return page, cases[APP]


def support_page(source: Path) -> str:
    view = body_of(swift(source / "Sources/AtomShared/SupportView.swift"), "SupportView")
    # ZE Pilot takes no donation: the block only shown with one is not ported.
    donation = re.search(r"if let donationPage\s*\{", view)
    require(donation, "SupportView no longer keeps the donation apart.")
    view = view[:donation.start()] + view[closing_brace(view, donation.end() - 1) + 1:]
    check_texts(literals(view), set(SUPPORT), "SupportView")
    emoji = re.search(r'icon:\s*\{\s*Text\("([^"]+)"\)', view)
    require(emoji, "SupportView's greeting has no emoji.")
    return emoji.group(1)


def feedback_page(source: Path) -> None:
    view = body_of(swift(source / "Sources/AtomShared/FeedbackView.swift"), "FeedbackView")
    check_texts(literals(view) - FEEDBACK_UNUSED, set(FEEDBACK), "FeedbackView")


def ios_settings() -> dict:
    """What the iOS app gives the shared form, so that both apps send feedback to the same places."""
    text = swift(IOS_SETTINGS)
    require("acceptsDonations: true" not in text, "The iOS app takes donations: the Android support screen has none.")

    def value(pattern: str, what: str) -> re.Match:
        found = re.search(pattern, text)
        require(found, f"{IOS_SETTINGS.name} no longer gives the feedback form {what} as this script reads it.")
        return found

    endpoint = value(r'formspreeEndpoint: URL\? = (?:nil|URL\(string: "([^"]+)"\))', "a Formspree endpoint")
    return {
        "endpoint": endpoint.group(1),
        "email": value(r'supportEmail: "([^"]+)"', "an email address").group(1),
        "repository": value(r'githubRepository: "([^"]+)"', "a repository").group(1),
        "subject": value(r'emailSubject: String\(localized: "([^"]+)"\)', "an email subject").group(1),
        "public": value(r"githubRepositoryIsPublic: (true|false)", "whether it is public").group(1),
    }


def translations(catalog: Path) -> dict[str, dict[str, str]]:
    strings = json.loads(catalog.read_text(encoding="utf-8"))["strings"]
    return {
        key: {
            language: entry.get("localizations", {}).get(language, {}).get("stringUnit", {}).get("value", fallback)
            for language, fallback in (("en", key), ("fr", None))
        }
        for key, entry in strings.items()
    }


def android_text(value: str) -> str:
    escaped = value.replace("\\", "\\\\").replace("'", "\\'").replace('"', '\\"').replace("\n", "\\n")
    escaped = escaped.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    return "\\" + escaped if escaped[:1] in ("@", "?") else escaped


def strings_file(revision: str, language: str, entries: list[tuple[str, str, bool]]) -> str:
    lines = [
        '<?xml version="1.0" encoding="utf-8"?>',
        f"<!-- Generated from Atom-Shared {revision[:7]} by scripts/sync-atom-shared.py. Do not edit. -->",
        "<resources>",
    ]
    for name, value, translatable in entries:
        if translatable or language == "en":
            attribute = "" if translatable else ' translatable="false"'
            lines.append(f'    <string name="{name}"{attribute}>{android_text(value)}</string>')
    return "\n".join(lines + ["</resources>", ""])


def vector(source: Path, revision: str) -> str:
    svg = (source / "GitHubLogo.imageset/GitHubLogo.svg").read_text(encoding="utf-8")
    box = re.search(r'viewBox="0 0 (\d+) (\d+)"', svg)
    paths = re.findall(r'<path d="([^"]+)"', svg)
    require(box and len(paths) == 1 and svg.count("<") == 3, "GitHubLogo.svg is no longer a single path.")
    width, height = box.groups()
    return "\n".join([
        '<?xml version="1.0" encoding="utf-8"?>',
        f"<!-- Generated from Atom-Shared {revision[:7]} by scripts/sync-atom-shared.py. Do not edit. -->",
        '<vector xmlns:android="http://schemas.android.com/apk/res/android"',
        f'    android:width="{width}dp" android:height="{height}dp"',
        f'    android:viewportWidth="{width}" android:viewportHeight="{height}">',
        f'    <path android:fillColor="#FF000000" android:pathData="{paths[0]}" />',
        "</vector>",
        "",
    ])


def pictures(assets: Path, imageset: str, name: str) -> dict[Path, bytes]:
    """The light and the dark picture of an image of the catalog."""
    folder = assets / f"{imageset}.imageset"
    contents = json.loads((folder / "Contents.json").read_text(encoding="utf-8"))
    found = {}
    for image in contents["images"]:
        # Three pixels to a dp: lint takes "nodpi" for no default at all.
        qualifier = "drawable-night-xxhdpi" if image.get("appearances") else "drawable-xxhdpi"
        picture = folder / image["filename"]
        found[RES / qualifier / f"{name}{picture.suffix}"] = picture.read_bytes()
    require(len(found) == 2, f"{imageset} no longer has a light and a dark picture.")
    return found


def kotlin_file(revision: str, page: dict, app: dict, support_emoji: str, settings: dict) -> str:
    def text(value: str | None) -> str:
        if value is None:
            return "null"
        return '"' + value.replace("\\", "\\\\").replace('"', '\\"').replace("$", "\\$") + '"'

    def label(link: str) -> str:
        # The portfolio is named by one of the page's own texts.
        return "atom_about_portfolio" if link == "portfolio" else f"atom_link_{link}"

    links = [
        f'        AtomLink(R.string.{label(link["id"])}, R.string.atom_link_{link["id"]}_url, R.drawable.{link["icon"]}),'
        for link in page["links"]
    ]
    apps = [
        f'        AtomApp({text(item["name"])}, R.string.atom_app_{item["id"]}, {text(item["url"])}, R.drawable.atom_icon_{item["id"]}),'
        for item in page["apps"]
    ]
    return "\n".join([
        f"// Generated from Atom-Shared {revision[:7]} by scripts/sync-atom-shared.py. Do not edit.",
        "",
        "package com.atom.zepilot.ui.about",
        "",
        "import androidx.annotation.DrawableRes",
        "import androidx.annotation.StringRes",
        "import com.atom.zepilot.R",
        "",
        "internal class AtomLink(@param:StringRes val label: Int, @param:StringRes val url: Int, @param:DrawableRes val icon: Int)",
        "",
        "internal class AtomApp(val name: String, @param:StringRes val description: Int, val url: String, @param:DrawableRes val icon: Int)",
        "",
        "/** What Atom-Shared shows in the iOS app. */",
        "internal object AtomShared {",
        f"    const val APP_NAME = {text(app['name'])}",
        f"    const val PAGE = {text(app['page'])}",
        f"    val repository: String? = {text(app['repository'] or None)}",
        "",
        f"    const val ABOUT_EMOJI = {text(page['emoji'])}",
        f"    const val SUPPORT_EMOJI = {text(support_emoji)}",
        "",
        "    val links = listOf(",
        *links,
        "    )",
        "",
        "    val apps = listOf(",
        *apps,
        "    )",
        "",
        "    /** Of the feedback form: the same as in the iOS app. */",
        f"    val formspreeEndpoint: String? = {text(settings['endpoint'])}",
        f"    const val SUPPORT_EMAIL = {text(settings['email'])}",
        f"    const val GITHUB_REPOSITORY = {text(settings['repository'])}",
        f"    const val GITHUB_REPOSITORY_IS_PUBLIC = {settings['public']}",
        "}",
        "",
    ])


def generate(source: Path, revision: str) -> dict[Path, bytes]:
    resources = source / "Sources/AtomShared/Resources"
    assets = resources / "Assets.xcassets"
    page, app = about_page(source)
    support_emoji = support_page(source)
    feedback_page(source)
    settings = ios_settings()
    shared = translations(resources / "Localizable.xcstrings")
    own = translations(IOS_STRINGS)

    entries: list[tuple[str, str, str | None, bool]] = []

    def localized(name: str, key: str, catalog: dict) -> None:
        require(key in catalog and catalog[key]["fr"], f"“{key}” has no French text in its string catalog.")
        english, french = (catalog[key][language].replace("%@", app["name"]) for language in ("en", "fr"))
        entries.append((name, english, french, True))

    for key, name in (ABOUT | SUPPORT | FEEDBACK).items():
        localized(name, key, shared)
    localized("atom_feedback_subject", settings["subject"], own)
    for item in page["apps"]:
        localized(f"atom_app_{item['id']}", item["description"], shared)
    for link in page["links"]:
        name = f"atom_link_{link['id']}"
        if link["id"] == "portfolio":
            entries.append((f"{name}_url", page["portfolio"]["english"], page["portfolio"]["french"], True))
        else:
            entries.append((name, link["label"], None, False))
            entries.append((f"{name}_url", link["url"], None, False))

    files: dict[Path, bytes] = {
        KOTLIN: kotlin_file(revision, page, app, support_emoji, settings).encode(),
        RES / "values/atom_shared.xml":
            strings_file(revision, "en", [(name, english, translatable) for name, english, _, translatable in entries]).encode(),
        RES / "values-fr/atom_shared.xml":
            strings_file(revision, "fr", [(name, french or "", translatable) for name, _, french, translatable in entries]).encode(),
        RES / "drawable/atom_github.xml": vector(assets, revision).encode(),
    }
    files |= pictures(assets, "AboutMeLandscape", "atom_about_landscape")
    for item in page["apps"]:
        files |= pictures(assets, item["image"], f"atom_icon_{item['id']}")
    return files


def generated_on_disk() -> set[Path]:
    """Every file a past run may have written: one that this run no longer makes is stale."""
    return {path for path in (*RES.glob("*/atom_*"), KOTLIN) if path.is_file()}


def main() -> int:
    parser = argparse.ArgumentParser(description="Regenerate the Android app's Atom-Shared content.")
    parser.add_argument("--check", action="store_true", help="fail when the generated files are out of date")
    parser.add_argument("--source", type=Path, help="an Atom-Shared checkout to read instead of the pinned revision")
    arguments = parser.parse_args()

    try:
        location, revision = package_pin()
        source = arguments.source.resolve() if arguments.source else checkout(location, revision)
        files = generate(source, revision)
    except Failure as failure:
        print(f"sync-atom-shared: {failure}", file=sys.stderr)
        return 1

    stale = sorted(path for path, data in files.items() if not path.is_file() or path.read_bytes() != data)
    obsolete = sorted(generated_on_disk() - set(files))
    if arguments.check:
        for path in stale + obsolete:
            print(f"sync-atom-shared: {path.relative_to(REPO)} is out of date", file=sys.stderr)
        if stale or obsolete:
            print("sync-atom-shared: run `python3 scripts/sync-atom-shared.py` and commit the result.", file=sys.stderr)
            return 1
        print(f"sync-atom-shared: the Android app matches Atom-Shared {revision[:7]}")
        return 0

    for path in stale:
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(files[path])
        print(f"sync-atom-shared: wrote {path.relative_to(REPO)}")
    for path in obsolete:
        path.unlink()
        print(f"sync-atom-shared: removed {path.relative_to(REPO)}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
