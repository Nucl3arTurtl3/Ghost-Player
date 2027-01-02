package android.net

/** Only names a file in Google Drive here. */
class Uri private constructor(val schemeSpecificPart: String) { companion object { fun fromParts(scheme: String, part: String?, fragment: String?) = Uri(part.orEmpty()) } }
