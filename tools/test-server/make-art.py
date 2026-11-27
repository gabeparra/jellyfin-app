import os, sys
from PIL import Image, ImageDraw, ImageFont
M = os.path.join(sys.argv[1], "media")
BOLD = "/usr/share/fonts/truetype/space-grotesk/SpaceGrotesk-Bold.ttf"

def grad(w, h, a, b):
    img = Image.new("RGB", (w, h)); px = img.load()
    for y in range(h):
        for x in range(w):
            t = (x / w * 0.6 + y / h * 0.4)
            px[x, y] = tuple(int(a[i] + (b[i] - a[i]) * t) for i in range(3))
    return img.resize((w, h))

def art(folder, title, a, b):
    small = lambda w, h: grad(w // 8, h // 8, a, b).resize((w, h), Image.BICUBIC)
    p = small(1000, 1500); d = ImageDraw.Draw(p)
    d.ellipse((150, 300, 850, 1000), outline=(255, 255, 255), width=12)
    d.text((500, 1200), title, font=ImageFont.truetype(BOLD, 86), fill="white", anchor="mm")
    p.save(os.path.join(folder, "poster.jpg"), quality=90)
    bd = small(1920, 1080); d = ImageDraw.Draw(bd)
    for i in range(6):
        d.ellipse((1100 + i * 60, 150 + i * 40, 1700 + i * 60, 750 + i * 40), outline=(255, 255, 255, 80), width=4)
    bd.save(os.path.join(folder, "backdrop.jpg"), quality=90)
    lg = Image.new("RGBA", (900, 260), (0, 0, 0, 0)); d = ImageDraw.Draw(lg)
    size = 96
    while d.textlength(title.upper(), font=ImageFont.truetype(BOLD, size)) > 860: size -= 4
    d.text((450, 130), title.upper(), font=ImageFont.truetype(BOLD, size), fill=(255, 255, 255, 255), anchor="mm")
    lg.save(os.path.join(folder, "logo.png"))

def nfo(path, tag, fields):
    body = "".join(f"  <{k}>{v}</{k}>\n" for k, v in fields)
    open(path, "w").write(f'<?xml version="1.0" encoding="utf-8" standalone="yes"?>\n<{tag}>\n{body}</{tag}>\n')

movies = [
    ("Neon Harbor (2024)", "Neon Harbor", (40, 20, 90), (0, 160, 200), 2024, "PG-13", 8.1,
     "A harbor pilot discovers the city's lights are signalling something no one else can read.", ["Sci-Fi", "Mystery"], "Every light is a message."),
    ("Glacier Run (2023)", "Glacier Run", (10, 40, 70), (180, 220, 255), 2023, "PG", 7.4,
     "Two rival guides race across a melting glacier to reach a stranded research team.", ["Adventure", "Drama"], "The ice won't wait."),
    ("Paper Moon Signal (2021)", "Paper Moon Signal", (90, 30, 20), (240, 170, 60), 2021, "PG", 6.9,
     "A late-night radio host keeps receiving calls from a listener who claims to live on the moon.", ["Comedy", "Drama"], None),
]
for folder, title, a, b, year, mpaa, rating, plot, genres, tagline in movies:
    f = os.path.join(M, "movies", folder)
    art(f, title, a, b)
    fields = [("title", title), ("year", year), ("mpaa", mpaa), ("rating", rating), ("plot", plot)] + [("genre", g) for g in genres]
    if tagline: fields.append(("tagline", tagline))
    nfo(os.path.join(f, "movie.nfo"), "movie", fields)

show = os.path.join(M, "shows", "Lantern Street")
art(show, "Lantern Street", (60, 20, 60), (240, 120, 80))
nfo(os.path.join(show, "tvshow.nfo"), "tvshow", [("title", "Lantern Street"), ("year", 2025), ("mpaa", "TV-14"), ("rating", 8.4),
    ("plot", "On a street where the lanterns never go out, each night brings a stranger with a story."),
    ("genre", "Drama"), ("genre", "Fantasy"), ("status", "Continuing"), ("premiered", "2025-01-06")])
names = ["The First Light", "Paper Lanterns", "What the Fog Kept"]
for e, name in enumerate(names, 1):
    nfo(os.path.join(show, "Season 01", f"Lantern Street - S01E0{e}.nfo"), "episodedetails",
        [("title", name), ("season", 1), ("episode", e), ("aired", f"2025-01-{6 + 7 * (e - 1):02d}"),
         ("plot", f"Episode {e}: {name}. The street remembers everyone who walks it.")])
print("art done")
