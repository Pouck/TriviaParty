"""Writes app/src/main/assets/kb-seed/traits.json: what a wrong answer has to have in common with the right one.

  python tools/kb/build_traits.py

  gender   "f" or "m", for people, characters and gods: a question about a queen never offers kings
  year     approximate birth year (negative before our era), for people: options come from the same period
  role     for mythological figures: "heros", "monstre" or "bete"

The tables are written from general knowledge; the generator only uses a trait when both the right answer and the
candidate have it, and falls back when too few candidates share it. Entities not listed here have no trait.
Geography traits (country, continent) are written by tools/maps/build_kb_maps.py into traits_geo.json.
"""
import json, os, re

ROOT = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', '..'))
SEED = ROOT + '/app/src/main/assets/kb-seed/'

FEMALE = set('''pandore medee kim-campbell jacqueline-riviere louise-bourgeois jeanne-darc sacagawea charlotte-corday charlize-theron aretha-franklin anne-hebert
gabrielle-roy barbara mary-shelley toni-morrison edith-piaf jane-austen ella-fitzgerald celine-dion elsie-macgill zaha-hadid
julia-morgan emily-bronte louise-forestier madonna jk-rowling marie-antoinette catherine-de-medicis la-reine-victoria
indira-gandhi elizabeth-ii eva-peron angela-merkel margaret-thatcher benazir-bhutto golda-meir rosa-parks cleopatra
minerve venus vesta artemis diane junon athena nike aphrodite hestia hera penelope circe les-sirenes sedna
la-tarasque la-bete-du-gevaudan meduse kiki la-fee-marraine alice ponyo emma-woodhouse chihiro guenievre sophie elizabeth-bennet
emma-bovary mathilde-loisel zelda sailor-moon sylvette natacha-fictional-character batwoman bianca-castafiore
melusine-fictional-character mathurine ariel jessie wonder-woman mulan ai-haibara chichi videl elastigirl cinderella catwoman
batgirl black-canary la-schtroumpfette nobara-kugisaki moana harley-quinn edna-mode bo-peep bulma snow-white becassine belle
minnie-mouse maleficent laureline yoko-tsuno-fictional-character falbala nico-robin nami elsa anna aaricia scarlet-witch
kriss-de-valnor maki-zenin mei satsuki gamora judy-hopps mary-poppins tinker-bell poison-ivy sakura-haruno kazuha-toyama ran-mouri
joie sadness captain-marvel-carol-danvers kir vermouth miss-havisham'''.split())

# people and characters that are a group, a firm, a duo or have no gender
# (comic creator duos such as job-et-derib are all men, so they carry "m")
NO_GENDER = set('''pikachu totoro e-t groot stitch panda le-chat-bus king-kong marsupilami-fictional-character forky luna
snohetta shreve-lamb-harmon unknown unknown-attributed-to-alexandros-of-antioch marguerite-therese
buste-darles-presume-representer-jules-cesar robert-e-howard-artwork-attribution-as-listed-on-wikipedia
romulus-et-remus les-korrigans arc-en-ciel-fictional-character'''.split())
# mythological beasts and monsters are not offered or excluded by gender
BEASTS = set('cerbere cyclope minotaure pegase le-phenix la-tarasque la-bete-du-gevaudan les-sirenes le-wendigo loiseau-tonnerre'.split())
GENDER_TYPES = {'person', 'political-figure', 'mythological-figure', 'deity', 'fictional-character'}

ROLE = {}
for i in 'arthur guenievre simba elsa black-panther aquaman thor'.split(): ROLE[i] = 'souverain'
for i in 'heracles hercule persee jason achille enee dedale romulus ulysse telemaque thesee bellerophon laocoon'.split(): ROLE[i] = 'heros'
for i in 'cerbere cyclope minotaure meduse les-sirenes la-tarasque la-bete-du-gevaudan le-wendigo'.split(): ROLE[i] = 'monstre'
ROLE['loiseau-tonnerre'] = 'bete'
for i in 'pegase le-phenix'.split(): ROLE[i] = 'bete'

YEARS = '''
john-singer-sargent 1856|sandro-botticelli 1445|peyo 1928|michelangelo 1475|greg 1931|akira-toriyama 1955|auguste-rodin 1840|morris 1923
leonardo-da-vinci 1452|herge 1907|rembrandt 1606|gos 1926|pablo-picasso 1881|jean-roba 1930|william-adolphe-bouguereau 1825|caravaggio 1571
vincent-van-gogh 1853|ilya-repin 1844|salvador-dali 1904|titian 1488|hieronymus-bosch 1450|johannes-vermeer 1632|andre-franquin 1924
jean-auguste-dominique-ingres 1780|georges-seurat 1859|jacques-martin 1921|jacques-louis-david 1748|alexandre-cabanel 1823|paul-landowski 1875
charles-barry 1795|emanuel-leutze 1816|carel-fabritius 1622|john-constable 1776|gustav-klimt 1862|claude-monet 1840|edvard-eriksen 1876
eugene-delacroix 1798|francisco-goya 1746|grant-wood 1891|james-mcneill-whistler 1834|adrian-smith 1944|frank-lloyd-wright 1867
thomas-gainsborough 1727|jean-francois-millet 1814|pierre-auguste-renoir 1841|lucien-de-gieter 1932|moshe-safdie 1938|paul-gauguin 1848
jean-honore-fragonard 1732|raphael 1483|jan-van-eyck 1390|edvard-munch 1863|edward-hopper 1882|claude-dubois 1947|j-m-w-turner 1775
bill-watterson 1958|edgar-degas 1834|augustus-welby-pugin 1812|andy-warhol 1928|yevgeny-vuchetich 1908|pieter-brueghel-the-elder 1525
antony-gormley 1950|jorn-utzon 1918|theodore-gericault 1791|katsushika-hokusai 1760|diego-velazquez 1599|roger-leloup 1933
stephen-sauvestre 1950|john-william-waterhouse 1849|edouard-manet 1832|louise-bourgeois 1911|paul-cezanne 1839|hans-holbein-the-younger 1497
joseph-pinchon 1871|henry-fuseli 1741|jeanne-darc 1412|emile-zola 1840|voltaire 1694|sacagawea 1788|ludwig-van-beethoven 1770|charles-perrault 1628
mick-jagger 1943|neil-armstrong 1930|jean-cabot 1450|fernand-de-magellan 1480|socrate -470|ernest-hemingway 1899|antonio-vivaldi 1678
ian-mckellen 1939|ibn-battuta 1304|charlotte-corday 1768|felix-leclerc 1914|thucydide -460|georges-brassens 1921|hayao-miyazaki 1941
charlize-theron 1975|aretha-franklin 1942|jean-sebastien-bach 1685|jean-reno 1948|francois-cluzet 1955|george-orwell 1903|miles-davis 1926
oscar-niemeyer 1907|joe-hisaishi 1950|chopin 1810|frank-herbert 1920|frederic-auguste-bartholdi 1834|bob-marley 1945|tchaikovski 1840
anne-hebert 1916|homere -800|francois-ier 1494|terry-fox 1958|samuel-de-champlain 1574|gabrielle-roy 1909|barbara 1930|roald-amundsen 1872
lord-durham 1792|mary-shelley 1797|john-williams 1932|marco-polo 1254|toni-morrison 1931|elvis-presley 1935|charles-aznavour 1924
louis-de-funes 1914|edith-piaf 1915|michel-de-montaigne 1533|gilles-vigneault 1928|james-cameron 1954|claude-debussy 1862|jane-austen 1775
gaston-miron 1928|hippocrate -460|f-scott-fitzgerald 1896|platon -428|ambroise-pare 1510|louis-armstrong 1901|jules-verne 1828|bong-joon-ho 1969
charles-trenet 1913|charlie-chaplin 1889|jean-pierre-jeunet 1953|maurice-ravel 1875|jacques-brel 1929|leonard-cohen 1934|iouri-gagarine 1934
freddie-mercury 1946|ella-fitzgerald 1917|johnny-hallyday 1943|mark-twain 1835|elsie-macgill 1905|andrew-lloyd-webber 1948|b-b-king 1925
jacques-cartier 1491|stanley-kubrick 1928|christophe-colomb 1451|duke-ellington 1899|michael-jackson 1958|diogene-de-sinope -412
shigeru-miyamoto 1952|celine-dion 1968|vasco-de-gama 1469|alexander-muir 1830|john-steinbeck 1902|steven-spielberg 1946|mozart 1756
james-naismith 1861|aristote -384|michel-tremblay 1942|arthur-conan-doyle 1859|joseph-armand-bombardier 1907|the-weeknd 1990|emile-nelligan 1879
victor-hugo 1802|elton-john 1947|robert-charlebois 1944|gutenberg 1400|albert-einstein 1879|alfred-hitchcock 1899|sergio-leone 1929|jeff-koons 1955
rob-vel 1909|rene-goscinny 1926|albert-uderzo 1927|osamu-tezuka 1928|job 1948|derib 1944|jean-van-hamme 1939|grzegorz-rosinski 1941|bob-de-groot 1941
turk 1946|vespasien 9|titus 39|pericles -495|suryavarman-ii 1090|antoni-gaudi 1852|louis-xiii 1601|andre-le-notre 1613|justinien 482|c-y-lee 1917
renzo-piano 1937|julia-morgan 1872|peter-cook 1936|john-a-roebling 1806|norman-foster 1935|cesar-pelli 1926|daniel-burnham 1846|zaha-hadid 1950
paul-abadie 1812|santiago-calatrava 1951|frank-gehry 1929|christopher-wren 1632|gerrit-rietveld 1888|hans-scharoun 1893|henry-bacon 1866
eero-saarinen 1910|sedefkar-mehmed-aga 1540|imre-steindl 1839|francisco-de-arruda 1470|tom-wright 1957|richard-rogers 1933|le-bernin 1598
constantin-brancusi 1876|pierre-dugua-de-mons 1558|robert-baldwin 1804|kim-campbell 1947|frederick-banting 1891|charles-best 1899|john-macleod 1876
james-collip 1892|philippe-ii -382|pompee -106|hadrien 76|marc-antoine -83|buzz-aldrin 1930|michael-collins 1930|robert-de-sorbon 1201
pierre-de-ronsard 1524|joachim-du-bellay 1522|henri-ii 1519|francois-ii 1544|charles-ix 1550|henri-iii 1551|hong-xiuquan 1814|kubilai-khan 1215
robert-falcon-scott 1868|juan-sebastian-elcano 1476|rouget-de-lisle 1760|maximilien-de-robespierre 1758|jean-paul-marat 1743
theodore-roosevelt 1858|gege-akutami 1992|agasias-ephese -100|augustus-saint-gaudens 1848|jean-chalgrin 1739|postnik-yakovlev 1520
giovanni-strazza 1818|raffaelle-monti 1818|myron -480|benvenuto-cellini 1500|antonio-canova 1757|vera-moukhina 1889|jerome-duquesnoy 1602
william-van-alen 1883|joseph-strauss 1870|ictinos -480|callicrates -480|anthemius-de-tralles 474|isidore-de-milet 442|ahmad-lahauri 1580
jean-tabary 1930|georges-bizet 1838|giuseppe-verdi 1813|giacomo-puccini 1858|gioachino-rossini 1792|camille-saint-saens 1835
modeste-moussorgski 1839|antonin-dvorak 1841|bedrich-smetana 1824|edvard-grieg 1843|igor-stravinsky 1882|erik-satie 1866|jacques-offenbach 1819
johann-strauss-fils 1825|johann-pachelbel 1653|georg-friedrich-haendel 1685|joseph-heller 1923|henry-david-thoreau 1817|william-faulkner 1897
charles-dickens 1812|emily-bronte 1818|bram-stoker 1847|william-golding 1911|john-milton 1608|aldous-huxley 1894|geoffrey-chaucer 1343
oscar-wilde 1854|lewis-carroll 1832|alexandre-dumas 1802|stendhal 1783|honore-de-balzac 1799|moliere 1622|gustave-flaubert 1821|albert-camus 1913
louis-hemon 1880|gaston-leroux 1868|carlo-collodi 1826|jrr-tolkien 1892|jk-rowling 1965|francis-ford-coppola 1939|ridley-scott 1937
chretien-de-troyes 1135|henri-iv 1553|louise-forestier 1941|madonna 1958|bruce-springsteen 1949|william-shakespeare 1564|harold-griffith 1894
james-till 1931|woodrow-lloyd 1913|giuseppe-garibaldi 1807|caton-le-jeune -95|john-diefenbaker 1895|alexandre-le-grand -356|marie-antoinette 1755
catherine-de-medicis 1519|solon -638|antonin-le-pieux 86|louis-hippolyte-la-fontaine 1807|auguste -63|la-reine-victoria 1819|marius -157
joseph-brant 1743|lech-walesa 1943|louis-xiv 1638|crassus -115|thomas-jefferson 1743|shah-jahan 1592|louis-xvi 1754|robert-borden 1854
barack-obama 1961|simon-bolivar 1783|indira-gandhi 1917|elizabeth-ii 1926|william-lyon-mackenzie-king 1874|justin-trudeau 1971|eva-peron 1919
jean-chretien 1934|george-washington 1732|abraham-lincoln 1809|ho-chi-minh 1890|angela-merkel 1954|mao-zedong 1893|fidel-castro 1926
margaret-thatcher 1925|franklin-d-roosevelt 1882|winston-churchill 1874|rene-levesque 1922|wilfrid-laurier 1841|louis-riel 1844
mustafa-kemal-ataturk 1881|benazir-bhutto 1953|golda-meir 1898|jawaharlal-nehru 1889|napoleon 1769|mahatma-gandhi 1869|pierre-trudeau 1919
mikhail-gorbatchev 1931|nelson-mandela 1918|emmanuel-macron 1977|deng-xiaoping 1904|rosa-parks 1913|martin-luther-king-jr 1929|cleopatra -69
lester-b-pearson 1897|john-f-kennedy 1917|charles-de-gaulle 1890|john-a-macdonald 1815|volodymyr-zelenskyy 1978|che-guevara 1928
emiliano-zapata 1879|salvador-allende 1908|gengis-khan 1162|akbar 1542|georges-pompidou 1911|valery-giscard-destaing 1926|francois-mitterrand 1916
jacques-chirac 1932|nicolas-sarkozy 1955|francois-hollande 1954|neville-chamberlain 1869|tony-blair 1953|boris-johnson 1964|george-iii 1738
edouard-vii 1841|george-v 1865|george-vi 1895|charles-iii 1948'''


def main():
    ents = {}
    for name in ('entities.json', 'entities_extra.json'):
        for e in json.load(open(SEED + name, encoding='utf-8')): ents[e['id']] = e
    names = {n['id']: n for n in json.load(open(SEED + 'names.json', encoding='utf-8'))}
    years = {}
    for part in YEARS.replace('\n', '|').split('|'):
        part = part.strip()
        if part: k, v = part.rsplit(' ', 1); years[k] = int(v)
    rows = {}
    for i, e in ents.items():
        typ = names.get(i, {}).get('type') or e['type']
        if typ in GENDER_TYPES and i not in NO_GENDER and i not in BEASTS and not (typ == 'person' and i.startswith('unknown')) and not (i.endswith('-fictional-character-pair')):
            rows.setdefault(i, {'id': i})['gender'] = 'f' if i in FEMALE else 'm'
    for i, y in years.items():
        assert i in ents, i
        rows.setdefault(i, {'id': i})['year'] = y
    for i, r in ROLE.items():
        assert i in ents, i
        rows.setdefault(i, {'id': i})['role'] = r
    for i in FEMALE: assert i in ents, i
    out = sorted(rows.values(), key=lambda r: r['id'])
    json.dump(out, open(SEED + 'traits.json', 'w', encoding='utf-8', newline='\n'), ensure_ascii=False, indent=1)
    print(len(out), 'rows;', sum(1 for r in out if r.get('gender') == 'f'), 'female,', sum(1 for r in out if 'year' in r), 'with a year')


main()
