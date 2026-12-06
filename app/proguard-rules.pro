# Glance creates action callbacks by reflection through their no-arg constructor.
-keep class * implements androidx.glance.appwidget.action.ActionCallback { <init>(); }
