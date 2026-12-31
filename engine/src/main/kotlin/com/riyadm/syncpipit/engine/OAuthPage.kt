package com.riyadm.syncpipit.engine

import android.content.Context
import android.text.TextUtils

/** The page the browser shows when the service sends it back: a Go template, on one line, without outside resources. */
internal object OAuthPage {
    /** Opens the app again; :app declares the matching intent filter. */
    const val RETURN_LINK = "syncpipit://connected"

    fun template(context: Context): String {
        fun text(id: Int) = TextUtils.htmlEncode(context.getString(id))
        return """
            <!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>SyncPipit</title><style>
            body{margin:0;min-height:100vh;display:flex;align-items:center;justify-content:center;background:#fff;color:#14212b;font:17px/1.5 system-ui,sans-serif}
            main{max-width:22rem;padding:2rem}
            i{display:block;width:3rem;height:3rem;border-radius:1rem 1rem 1rem .25rem;background:#ff8a50;margin-bottom:1.5rem}
            h1{font-size:1.6rem;line-height:1.2;margin:0 0 .5rem}p{margin:0 0 1.5rem;color:#50606c}small{display:block;overflow-wrap:anywhere;color:#50606c}
            a{display:inline-block;padding:.8rem 1.4rem;border-radius:1rem;background:#14212b;color:#fff;text-decoration:none;font-weight:600}
            @media(prefers-color-scheme:dark){body{background:#0e171e;color:#e7edf2}p,small{color:#a9b7c2}a{background:#ffb58f;color:#331000}}
            </style></head><body><main><i></i>
            {{if .OK}}<h1>${text(R.string.engine_page_done_title)}</h1><p>${text(R.string.engine_page_done_text)}</p>
            {{else}}<h1>${text(R.string.engine_page_failed_title)}</h1><p>${text(R.string.engine_page_failed_text)}</p>{{end}}
            <a href="$RETURN_LINK">${text(R.string.engine_page_done_button)}</a>
            {{if not .OK}}<p></p><small>{{.Description}}</small>{{end}}</main></body></html>
        """.lines().joinToString("") { it.trim() }
    }
}
