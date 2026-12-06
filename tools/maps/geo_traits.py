"""Which country a place belongs to (English name as in countries.py), for places that are not countries, capitals,
states or provinces (those come from the maps themselves). Written from general knowledge."""

PLACES = {
 'France': 'le-havre carcassonne paris orleans domremy saint-malo versailles chartres chenonceaux tarascon arles giverny brouage la-bastille '
           'le-palais-garnier le-mont-saint-michel le-palais-de-la-cite le-chateau-de-chambord arc-de-triomphe notre-dame-de-paris-building-or-site '
           'eiffel-tower sacre-coeur-basilica palace-of-versailles chateau-de-chenonceau cathedrale-de-chartres centre-pompidou mont-blanc '
           'le-louvre le-musee-de-lorangerie musee-dorsay musee-marmottan-monet musee-rodin musee-fabre seine la-loire le-cher la-bretagne corse '
           'gevaudan vallee-de-la-loire couvent-de-la-presentation',
 'Italy': 'florence venice rome pise palerme naples milan la-colonne-trajane milan-cathedral leaning-tower-of-pisa '
          'pantheon-rome colosseum-building-or-site santa-maria-delle-grazie santa-maria-della-vittoria loggia-dei-lanzi vesuve sicile apennins '
          'musee-du-bargello galerie-des-offices galerie-borghese tibre la-sardaigne',
 'Spain': 'madrid barcelone grenade bilbao seville la-sagrada-familia casa-mila casa-batllo alhambra-building-or-site metropolis-building '
          'guggenheim-museum-bilbao musee-reina-sofia musee-du-prado tage majorque',
 'United Kingdom': 'london glasgow gateshead lloyds-building the-shard 30-st-mary-axe big-ben st-pauls-cathedral palace-of-westminster palais-de-buckingham '
          'national-gallery wallace-collection tate-britain tamise suffolk',
 'Germany': 'berlin schwangau le-mur-de-berlin neuschwanstein-castle berlin-philharmonie glyptotheque-de-munich',
 'United States of America': 'los-angeles new-york-city san-francisco san-simeon milwaukee washington saint-louis charlottesville chicago dallas montgomery '
          'honolulu seattle lincoln-memorial fallingwater one-world-trade-center gateway-arch empire-state-building monticello golden-gate-bridge-building-or-site '
          'hearst-castle solomon-r-guggenheim-museum flatiron-building brooklyn-bridge milwaukee-art-museum chrysler-building bibliotheque-huntington '
          'cimetiere-de-rock-creek le-mont-rushmore mont-rainier yosemite-valley yellowstone-national-park grand-canyon denali oahu moma '
          'art-institute-of-chicago metropolitan-museum-of-art j-paul-getty-museum neue-galerie detroit-institute-of-arts musee-des-beaux-arts-de-boston '
          'mississippi pennsylvanie etat-de-new-york etat-de-washington iowa vallee-de-la-mort desert-des-mojaves',
 'Canada': 'iqaluit ottawa le-grand-sudbury montreal toronto saint-boniface saint-lin kitchener winnipeg vancouver victoria la-voie-maritime-du-saint-laurent '
           'la-forteresse-de-louisbourg habitat-67 cn-tower montagnes-rocheuses le-mont-logan le-bouclier-canadien le-grand-lac-de-lours niagara-falls lake-louise '
           'banff-national-park saint-lawrence-river mont-thor lile-de-baffin lile-du-cap-breton ile-manitoulin ile-de-vancouver la-baie-dhudson baie-de-fundy '
           'terre-neuve le-yukon le-quebec terre-neuve-aujourdhui-terre-neuve-et-labrador le-nouveau-brunswick ontario lac-saint-jean saskatchewan '
           'lile-du-prince-edouard le-nunavut la-colombie-britannique les-territoires-du-nord-ouest la-vallee-de-lokanagan le-mackenzie',
 'Russia': 'moscow volgograd saint-petersbourg saint-basils-cathedral musee-de-lermitage galerie-tretiakov neva oural',
 'Austria': 'graz vienne kunsthaus-graz belvedere kunsthistorisches-museum museum-histoire-naturelle-de-vienne',
 'Netherlands': 'amsterdam utrecht la-haye rietveld-schroder-house rijksmuseum mauritshuis musee-van-gogh musee-kroller-muller',
 'Belgium': 'anvers bruxelles antwerp-port-house eglise-notre-dame-de-bruges cathedrale-saint-bavon musees-royaux-des-beaux-arts-de-belgique',
 'China': 'hong-kong-skyline-jpg pekin shanghai lhassa xian ming-et-qing potala-palace beijing-national-stadium great-wall-of-china oriental-pearl-tower '
          'forbidden-city-building-or-site huangpu',
 'Japan': 'tokyo nagasaki tokyo-skytree mount-fuji honshu',
 'India': 'agra calicut gujarat taj-mahal',
 'Greece': 'delphes athenes parthenon acropole ithaque la-crete rhodes',
 'Turkey': 'istanbul sultan-ahmed-mosque hagia-sophia',
 'Egypt': 'giza-pyramid-complex la-grande-pyramide-de-kheops le-canal-de-suez pyramides-de-gizeh vallee-des-rois le-nil',
 'Mexico': 'mexico-city teotihuacan pyramid-of-the-sun-teotihuacan',
 'Brazil': 'brasilia rio-de-janeiro congres-national-du-bresil corcovado iguazu-falls',
 'Australia': 'canberra sydney perth sydney-opera-house-building-or-site great-barrier-reef uluru swan',
 'Portugal': 'lisbonne belem-tower',
 'Poland': 'varsovie cracovie musee-czartoryski',
 'Hungary': 'budapest hungarian-parliament-building',
 'Czechia': 'prague dancing-house',
 'Ireland': 'dublin liffey',
 'Denmark': 'copenhague oresund-bridge',
 'Norway': 'oslo oslo-opera-house musee-national-de-norvege',
 'Switzerland': '',
 'Vatican': 'cite-du-vatican sistine-chapel st-peters-basilica musees-du-vatican pinacotheque-vaticane',
 'Israel': 'jerusalem church-of-the-holy-sepulchre',
 'Jordan': 'petra',
 'Iraq': 'bagdad tigre',
 'United Arab Emirates': 'dubai burj-al-arab burj-khalifa',
 'Malaysia': 'kuala-lumpur petronas-towers',
 'Taiwan': 'taipei taipei-101',
 'Singapore': 'marina-bay-sands',
 'Cambodia': 'angkor-wat',
 'Thailand': 'bangkok wat-muang',
 'Indonesia': 'borobudur java',
 'Mali': 'djenne great-mosque-of-djenne',
 'Dem. Rep. Congo': 'kinshasa congo',
 'South Africa': 'le-cap montagne-de-la-table',
 'Tanzania': 'mount-kilimanjaro',
 'Zambia': 'victoria-falls',
 'Nepal': 'mount-everest',
 'Argentina': 'tupungato',
 'Chile': 'santiago-du-chili lile-de-paques',
 'Peru': 'lima machu-picchu',
 'Venezuela': 'caracas',
 'Cuba': '',
}

# places with no single country: continent only (key = continent id of the maps)
CONTINENT_ONLY = {
 'europe': 'alps les-carpates pyrenees danube mer-du-nord la-mediterranee',
 'afrique': 'lac-victoria le-sahara',
 'asie': 'lhimalaya desert-darabie desert-de-gobi mer-caspienne',
 'amerique-du-sud': 'andes desert-datacama',
 'amerique-du-nord': 'lac-michigan lac-superieur lac-ontario lac-erie lac-huron',
}
