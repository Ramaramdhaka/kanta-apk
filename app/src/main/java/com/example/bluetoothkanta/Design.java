package com.example.bluetoothkanta;

import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.*;
import android.view.*;
import android.widget.*;
import android.content.res.ColorStateList;

final class Design {
    static final int RED=0xffdf101c, INK=0xff19181b, LINE=0xffdedde1, SOFT=0xfff3f2f4;
    static int dp(Context c,float n){return Math.round(n*c.getResources().getDisplayMetrics().density);}
    static Drawable surface(Context c,int fill,int edge,int radius){
        GradientDrawable d=new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(c,radius));
        if(edge!=0)d.setStroke(dp(c,1),edge);
        return new RippleDrawable(ColorStateList.valueOf(0x22000000),d,null);
    }
    static TextView word(Context c,String s,int size,int color){
        TextView v=new TextView(c);
        v.setText(s); v.setTextSize(size); v.setTextColor(color);
        v.setGravity(Gravity.CENTER);
        v.setTypeface(Typeface.DEFAULT_BOLD);
        return v;
    }
    static void pulse(View v){
        if(!android.animation.ValueAnimator.areAnimatorsEnabled())return;
        v.setScaleX(.93f); v.setScaleY(.93f);
        v.animate().scaleX(1).scaleY(1).setDuration(175).start();
    }
    static class Brand extends View {
        final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
        final Path path=new Path();
        {
            path.moveTo(8,35);path.lineTo(23,35);path.quadTo(26,35,28,31);
            path.lineTo(44,3);path.lineTo(60,3);path.lineTo(42,35);
            path.quadTo(37,46,26,46);path.lineTo(1,46);path.close();
            path.moveTo(99,3);path.lineTo(93,14);path.lineTo(70,14);path.quadTo(67,14,65,18);
            path.lineTo(57,32);path.quadTo(55,35,59,35);path.lineTo(72,35);path.lineTo(76,28);
            path.lineTo(65,28);path.lineTo(70,19);path.lineTo(95,19);path.lineTo(80,46);
            path.lineTo(51,46);path.quadTo(35,46,44,30);path.lineTo(54,13);path.quadTo(60,3,71,3);path.close();
        }
        Brand(Context c,int width,int color){
            super(c); paint.setColor(color); setContentDescription("JG");
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(dp(c,width),dp(c,width/2f));
            lp.gravity=Gravity.CENTER;setLayoutParams(lp);
        }
        protected void onDraw(Canvas canvas){
            canvas.scale(getWidth()/100f,getHeight()/50f);
            canvas.drawPath(path,paint);
        }
    }
    static class Scale extends View {
        final Paint p=new Paint(Paint.ANTI_ALIAS_FLAG);
        final Path marker=new Path();
        Scale(Context c){super(c);}
        protected void onDraw(Canvas canvas){
            int mid=getWidth()/2,step=dp(getContext(),8),h=getHeight();
            p.setStrokeWidth(dp(getContext(),1));p.setColor(0xff959297);
            for(int i=1;i*step<=mid;i++){
                int y=h-(i%5==0?h*2/3:h/3);
                canvas.drawLine(mid+i*step,y,mid+i*step,h,p);
                canvas.drawLine(mid-i*step,y,mid-i*step,h,p);
            }
            p.setColor(RED);p.setStrokeWidth(dp(getContext(),2));
            canvas.drawLine(mid,h/3,mid,h,p);
            marker.reset();marker.moveTo(mid-step*.6f,0);marker.lineTo(mid+step*.6f,0);
            marker.lineTo(mid,h*.24f);marker.close();canvas.drawPath(marker,p);
        }
    }
    static TextView control(LinearLayout row,String label,String glyph,boolean primary,Runnable action){
        Context c=row.getContext();
        LinearLayout col=new LinearLayout(c);
        col.setOrientation(LinearLayout.VERTICAL);col.setGravity(Gravity.CENTER);
        row.addView(col,new LinearLayout.LayoutParams(0,-2,1));
        int size=dp(c,primary?68:54);
        TextView icon=word(c,glyph,23,primary?Color.WHITE:INK);
        icon.setBackground(surface(c,primary?RED:Color.WHITE,primary?0:LINE,60));
        icon.setElevation(dp(c,2));icon.setContentDescription(label);
        icon.setFocusable(true);icon.setOnClickListener(v->{pulse(v);action.run();});
        col.addView(icon,size,size);
        TextView caption=word(c,label,14,INK);caption.setPadding(0,dp(c,5),0,0);
        col.addView(caption);caption.setOnClickListener(v->icon.performClick());
        return icon;
    }
}
